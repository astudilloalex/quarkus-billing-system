package com.astudillo.billing.certificate.application;

import com.astudillo.billing.certificate.domain.*;
import com.astudillo.billing.audit.application.AuditService;
import com.astudillo.billing.audit.domain.AuditEvent.*;
import com.astudillo.billing.shared.application.TransactionRunner;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.application.CallerContext;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.*;

@ApplicationScoped
public class CertificateService {
    private final CertificateRepository repository;
    private final IssuerRepository issuers;
    private final CertificateProtector protector;

    private final TransactionRunner tx;
    private final AuditService audit;
    public CertificateService(CertificateRepository repository, IssuerRepository issuers, CertificateProtector protector,
                              TransactionRunner tx,AuditService audit) {
        this.repository=repository;this.issuers=issuers;this.protector=protector;this.tx=tx;this.audit=audit;
    }

    public Uni<Void> requireIssuer(CallerContext caller, UUID issuer) {
        if (!caller.permits(Permission.CONFIGURE)) throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,
                "FORBIDDEN", "You do not have permission for this operation.");
        return issuers.findIssuer(caller.tenantId(), issuer).map(value -> {
            value.orElseThrow(CertificateService::notFound); return null;
        });
    }

    public Uni<CertificateMetadata> upload(CallerContext caller, UUID issuer, byte[] archive, char[] password) {
        return requireIssuer(caller, issuer).chain(ignored ->
            protector.protect(caller.tenantId(), issuer, UUID.randomUUID(), archive, password))
            .chain(protectedValue->tx.inTransaction(()->repository.replaceAndReport(protectedValue).chain(replaced->{
                Uni<Void> entries=Uni.createFrom().voidItem();
                for(UUID id:replaced.deactivated())entries=entries.chain(()->audit.recorded(caller,Action.CERTIFICATE_DEACTIVATED,ResourceType.CERTIFICATE,id));
                return entries.chain(()->audit.recorded(caller,Action.CERTIFICATE_ACTIVATED,ResourceType.CERTIFICATE,replaced.active().id()))
                        .replaceWith(replaced.active());
            }))).eventually(() -> { Arrays.fill(archive,(byte)0); Arrays.fill(password,'\0'); });
    }

    public Uni<List<CertificateMetadata>> list(CallerContext caller, UUID issuer) {
        return requireIssuer(caller, issuer).chain(ignored -> repository.list(caller.tenantId(), issuer));
    }

    public Uni<CertificateMetadata> get(CallerContext caller, UUID issuer, UUID id) {
        return requireIssuer(caller, issuer).chain(ignored -> repository.find(caller.tenantId(), issuer, id))
                .map(value -> value.orElseThrow(CertificateService::notFound));
    }

    public Uni<Void> deactivate(CallerContext caller, UUID issuer, UUID id) {
        return requireIssuer(caller, issuer).chain(ignored -> tx.inTransaction(()->repository.deactivateAndReport(caller.tenantId(),issuer,id)
                .chain(result->{
                    if(!result.found())throw notFound();
                    return result.changed()?audit.recorded(caller,Action.CERTIFICATE_DEACTIVATED,ResourceType.CERTIFICATE,id):Uni.createFrom().voidItem();
                })));
    }

    /** Reparse and check validity at signing time; never fall back to historical versions. */
    public Uni<Optional<SigningIdentity>> activeIdentity(UUID tenant, UUID issuer) {
        return repository.active(tenant, issuer).chain(value -> value.isEmpty() ?
            Uni.createFrom().item(Optional.empty()) : protector.unlock(value.get()).map(Optional::of));
    }

    public static UseCaseFailure notFound() {
        return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found.");
    }
}
