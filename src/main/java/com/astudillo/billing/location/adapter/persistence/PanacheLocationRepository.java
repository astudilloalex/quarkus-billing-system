package com.astudillo.billing.location.adapter.persistence;

import com.astudillo.billing.issuer.adapter.persistence.IssuerEntity;
import com.astudillo.billing.issuer.adapter.persistence.PanacheIssuerRepository;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.application.LocationService;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.shared.adapter.persistence.PostgresFailures;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.RecordStatus;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.util.*;
import java.util.function.UnaryOperator;

@ApplicationScoped
public class PanacheLocationRepository implements LocationRepository {
    private final PanacheIssuerRepository issuers;
    private final EstablishmentRows establishments;
    private final EmissionPointRows points;

    public PanacheLocationRepository(PanacheIssuerRepository issuers, EstablishmentRows establishments, EmissionPointRows points) {
        this.issuers = issuers; this.establishments = establishments; this.points = points;
    }

    private Uni<IssuerEntity> issuer(UUID tenant, UUID id, boolean lock) {
        var query = issuers.find("tenantId = ?1 and id = ?2", tenant, id);
        if (lock) query.withLock(LockModeType.PESSIMISTIC_WRITE);
        return query.firstResult().onItem().ifNull().failWith(LocationService::notFound);
    }
    private Uni<EstablishmentEntity> establishment(UUID tenant, UUID id, boolean lock) {
        var query = establishments.find("tenantId = ?1 and id = ?2", tenant, id);
        if (lock) query.withLock(LockModeType.PESSIMISTIC_WRITE);
        return query.firstResult().onItem().ifNull().failWith(LocationService::notFound);
    }

    @Override
    public Uni<Establishment> insertEstablishment(Establishment item) {
        return Panache.withTransaction(() -> issuer(item.tenantId(), item.issuerId(), true).chain(parent -> {
            LocationService.requireActive(parent.status);
            return establishments.persistAndFlush(new EstablishmentEntity(item)).map(EstablishmentEntity::toDomain);
        })).onFailure(e -> PostgresFailures.uniqueConstraint(e, "uq_establishment_issuer_code"))
                .transform(e -> duplicate());
    }

    @Override
    public Uni<EmissionPoint> insertPoint(EmissionPoint item) {
        // Lock ancestry in issuer → establishment order. A parent PATCH cannot
        // race the active-state check and insert.
        return Panache.withTransaction(() -> Panache.getSession().chain(session ->
                session.createQuery("select e.issuerId from EstablishmentEntity e where e.tenantId = :tenant and e.id = :id", UUID.class)
                    .setParameter("tenant", item.tenantId()).setParameter("id", item.establishmentId())
                    .getSingleResultOrNull())
            .onItem().ifNull().failWith(LocationService::notFound)
            .chain(parentId -> issuer(item.tenantId(), parentId, true))
            .chain(parent -> {
                LocationService.requireActive(parent.status);
                return establishment(item.tenantId(), item.establishmentId(), true);
            }).chain(parent -> {
                LocationService.requireActive(parent.status);
                return points.persistAndFlush(new EmissionPointEntity(item)).map(EmissionPointEntity::toDomain);
            })).onFailure(e -> PostgresFailures.uniqueConstraint(e, "uq_emission_point_establishment_code"))
                .transform(e -> duplicate());
    }

    @Override
    public Uni<Optional<Establishment>> findEstablishment(UUID tenant, UUID issuer, UUID id) {
        return Panache.withSession(() -> establishments.find("tenantId = ?1 and issuerId = ?2 and id = ?3",
                tenant, issuer, id).firstResult().map(e -> Optional.ofNullable(e).map(EstablishmentEntity::toDomain)));
    }

    @Override
    public Uni<Optional<EmissionPoint>> findPoint(UUID tenant, UUID establishment, UUID id) {
        return Panache.withSession(() -> points.find("tenantId = ?1 and establishmentId = ?2 and id = ?3",
                tenant, establishment, id).firstResult().map(e -> Optional.ofNullable(e).map(EmissionPointEntity::toDomain)));
    }

    @Override
    public Uni<List<Establishment>> listEstablishments(UUID tenant, UUID issuer, RecordStatus status, UUID after, int limit) {
        return Panache.withSession(() -> issuer(tenant, issuer, false).chain(parent -> {
            var query = after == null
                ? establishments.find("tenantId = ?1 and issuerId = ?2 and status = ?3 order by id", tenant, issuer, status)
                : establishments.find("tenantId = ?1 and issuerId = ?2 and status = ?3 and id > ?4 order by id", tenant, issuer, status, after);
            return query.range(0, limit-1).list().map(rows -> rows.stream().map(EstablishmentEntity::toDomain).toList());
        }));
    }

    @Override
    public Uni<List<EmissionPoint>> listPoints(UUID tenant, UUID establishment, RecordStatus status, UUID after, int limit) {
        return Panache.withSession(() -> establishment(tenant, establishment, false).chain(parent -> {
            var query = after == null
                ? points.find("tenantId = ?1 and establishmentId = ?2 and status = ?3 order by id", tenant, establishment, status)
                : points.find("tenantId = ?1 and establishmentId = ?2 and status = ?3 and id > ?4 order by id", tenant, establishment, status, after);
            return query.range(0, limit-1).list().map(rows -> rows.stream().map(EmissionPointEntity::toDomain).toList());
        }));
    }

    @Override
    public Uni<Optional<Establishment>> updateEstablishment(UUID tenant, UUID issuer, UUID id, UnaryOperator<Establishment> change) {
        return Panache.withTransaction(() -> establishments.find("tenantId = ?1 and issuerId = ?2 and id = ?3",
                tenant, issuer, id).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult().map(entity -> {
                    if (entity == null) return Optional.empty();
                    var updated = change.apply(entity.toDomain()); entity.apply(updated); return Optional.of(updated);
                }));
    }

    @Override
    public Uni<Optional<EmissionPoint>> updatePoint(UUID tenant, UUID establishment, UUID id, UnaryOperator<EmissionPoint> change) {
        return Panache.withTransaction(() -> points.find("tenantId = ?1 and establishmentId = ?2 and id = ?3",
                tenant, establishment, id).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult().map(entity -> {
                    if (entity == null) return Optional.empty();
                    var updated = change.apply(entity.toDomain()); entity.apply(updated); return Optional.of(updated);
                }));
    }

    @Override
    public Uni<Optional<EmissionSite>> resolvePoint(UUID tenant, UUID id) {
        return Panache.withSession(() -> points.find("tenantId = ?1 and id = ?2", tenant, id).firstResult()
            .chain(point -> {
                if (point == null) return Uni.createFrom().item(Optional.empty());
                return establishment(tenant, point.establishmentId, false).chain(est ->
                    issuer(tenant, est.issuerId, false).map(parent -> Optional.of(
                        new EmissionSite(parent.toDomain(), est.toDomain(), point.toDomain()))));
            }));
    }

    @Override
    public Uni<Optional<EmissionSite>> lockForIssuance(UUID tenant,UUID expectedIssuer,UUID pointId) {
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for issuance hierarchy."));
            // Read only immutable parent IDs first, then acquire actual row
            // locks in parent-to-child order. No stale entity is cached by
            // the ID projections.
            return session.createQuery("select p.establishmentId from EmissionPointEntity p where p.tenantId=:tenant and p.id=:point",UUID.class)
                    .setParameter("tenant",tenant).setParameter("point",pointId).getSingleResultOrNull()
                    .chain(estId->{
                        if(estId==null)return Uni.createFrom().item(Optional.empty());
                        return session.createQuery("select e.issuerId from EstablishmentEntity e where e.tenantId=:tenant and e.id=:est",UUID.class)
                                .setParameter("tenant",tenant).setParameter("est",estId).getSingleResultOrNull()
                                .chain(issuerId->{
                                    if(!expectedIssuer.equals(issuerId))return Uni.createFrom().item(Optional.empty());
                                    return issuer(tenant,issuerId,true).chain(parent->establishment(tenant,estId,true)
                                            .chain(est->points.find("tenantId = ?1 and id = ?2",tenant,pointId)
                                                    .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult()
                                                    .map(point->point==null?Optional.empty():Optional.of(
                                                            new EmissionSite(parent.toDomain(),est.toDomain(),point.toDomain())))));
                                });
                    });
        });
    }

    private static UseCaseFailure duplicate() {
        return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT, "LOCATION_CODE_CONFLICT",
                "This code already exists under the selected parent.");
    }
}
