package com.astudillo.billing.certificate.adapter.persistence;

import com.astudillo.billing.certificate.application.*;
import com.astudillo.billing.certificate.domain.CertificateMetadata;
import com.astudillo.billing.issuer.adapter.persistence.PanacheIssuerRepository;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.util.*;

@ApplicationScoped
public class PanacheCertificateRepository implements PanacheRepositoryBase<CertificateEntity,UUID>, CertificateRepository {
    private final PanacheIssuerRepository issuers;
    public PanacheCertificateRepository(PanacheIssuerRepository issuers) { this.issuers=issuers; }

    private Uni<Void> lockIssuer(UUID tenant,UUID issuer) {
        return issuers.find("tenantId = ?1 and id = ?2",tenant,issuer)
            .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult()
            .onItem().ifNull().failWith(CertificateService::notFound).replaceWithVoid();
    }

    @Override
    public Uni<Replacement> replaceAndReport(ProtectedCertificate item) {
        UUID tenant=item.tenantId(), issuer=item.metadata().issuerId();
        return Panache.withTransaction(() -> lockIssuer(tenant,issuer)
            .chain(()->find("tenantId=?1 and issuerId=?2 and active=true",tenant,issuer).list())
            .chain(old->{
                var deactivated=old.stream().map(row->row.id).toList();
                // Flush the old active flags before inserting the new active version.
                old.forEach(row->row.active=false);
                return flush().chain(()->persistAndFlush(new CertificateEntity(item))
                        .map(row->new Replacement(row.metadata(),deactivated)));
            }));
    }

    @Override
    public Uni<List<CertificateMetadata>> list(UUID tenant,UUID issuer) {
        return Panache.withSession(() -> find("tenantId = ?1 and issuerId = ?2 order by id",tenant,issuer).list()
                .map(rows -> rows.stream().map(CertificateEntity::metadata).toList()));
    }

    @Override
    public Uni<Optional<CertificateMetadata>> find(UUID tenant,UUID issuer,UUID certificate) {
        return Panache.withSession(() -> find("tenantId = ?1 and issuerId = ?2 and id = ?3",tenant,issuer,certificate)
            .firstResult().map(e -> Optional.ofNullable(e).map(CertificateEntity::metadata)));
    }

    @Override
    public Uni<Deactivation> deactivateAndReport(UUID tenant,UUID issuer,UUID certificate) {
        return Panache.withTransaction(() -> lockIssuer(tenant,issuer)
                .chain(() -> find("tenantId = ?1 and issuerId = ?2 and id = ?3",tenant,issuer,certificate).<CertificateEntity>firstResult())
                .map(e -> { if(e==null)return new Deactivation(false,false);
                    boolean changed=e.active;e.active=false;return new Deactivation(true,changed); }));
    }

    @Override
    public Uni<Optional<ProtectedCertificate>> active(UUID tenant,UUID issuer) {
        return Panache.withSession(() -> find("tenantId = ?1 and issuerId = ?2 and active = true",tenant,issuer)
            .firstResult().map(e -> Optional.ofNullable(e).map(CertificateEntity::protectedValue)));
    }
    @Override
    public Uni<Optional<ProtectedCertificate>> activeVersion(UUID tenant,UUID issuer,UUID certificate) {
        return Panache.withSession(() -> find("tenantId = ?1 and issuerId = ?2 and id = ?3 and active = true",tenant,issuer,certificate)
            .firstResult().map(e -> Optional.ofNullable(e).map(CertificateEntity::protectedValue)));
    }
}
