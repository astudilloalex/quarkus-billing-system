package com.astudillo.billing.issuer.adapter.persistence;

import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.shared.adapter.persistence.PostgresFailures;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.RecordStatus;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.hibernate.reactive.panache.PanacheRepositoryBase;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

@ApplicationScoped
public class PanacheIssuerRepository implements PanacheRepositoryBase<IssuerEntity, UUID>, IssuerRepository {
    @Override
    public Uni<Issuer> insert(Issuer issuer) {
        return Panache.withTransaction(() -> persistAndFlush(new IssuerEntity(issuer)).map(IssuerEntity::toDomain))
            .onFailure(failure -> PostgresFailures.uniqueConstraint(failure, "uq_issuers_tenant_tax_id"))
            .transform(failure -> new UseCaseFailure(UseCaseFailure.Kind.CONFLICT, "ISSUER_TAX_ID_CONFLICT",
                    "An issuer with this tax ID already exists."));
    }

    @Override
    public Uni<Optional<Issuer>> findIssuer(UUID tenantId, UUID id) {
        return Panache.withSession(() -> find("tenantId = ?1 and id = ?2", tenantId, id).firstResult()
                .map(entity -> Optional.ofNullable(entity).map(IssuerEntity::toDomain)));
    }

    @Override
    public Uni<List<Issuer>> list(UUID tenantId, RecordStatus status, UUID after, int limit) {
        return Panache.withSession(() -> {
            var query = after == null
                    ? find("tenantId = ?1 and status = ?2 order by id", tenantId, status)
                    : find("tenantId = ?1 and status = ?2 and id > ?3 order by id", tenantId, status, after);
            return query.range(0, limit - 1).list().map(rows -> rows.stream().map(IssuerEntity::toDomain).toList());
        });
    }

    @Override
    public Uni<Optional<Issuer>> update(UUID tenantId, UUID id, UnaryOperator<Issuer> change) {
        return Panache.withTransaction(() -> find("tenantId = ?1 and id = ?2", tenantId, id)
                .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult().map(entity -> {
                    if (entity == null) return Optional.empty();
                    Issuer updated = change.apply(entity.toDomain());
                    entity.apply(updated);
                    return Optional.of(updated);
                }));
    }
}
