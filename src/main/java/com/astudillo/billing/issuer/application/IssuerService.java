package com.astudillo.billing.issuer.application;

import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.shared.application.Change;
import com.astudillo.billing.shared.application.KeysetPage;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.FieldViolation;
import com.astudillo.billing.shared.domain.RecordStatus;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@ApplicationScoped
public class IssuerService {
    public record Create(String taxId, String legalName, String tradeName, String headOfficeAddress,
                         boolean accountingRequired, String specialTaxpayerNumber, String withholdingAgentCode,
                         boolean rimpeTaxpayer, SriEnvironment environment) {}

    public record Patch(Change<String> legalName, Change<String> tradeName, Change<String> headOfficeAddress,
                        Change<Boolean> accountingRequired, Change<String> specialTaxpayerNumber,
                        Change<String> withholdingAgentCode, Change<Boolean> rimpeTaxpayer,
                        Change<SriEnvironment> environment, Change<RecordStatus> status) {}

    private final IssuerRepository repository;

    public IssuerService(IssuerRepository repository) { this.repository = repository; }

    public Uni<Issuer> create(CallerContext caller, Create input) {
        require(caller, CallerContext.Permission.CONFIGURE);
        try {
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            return repository.insert(new Issuer(UUID.randomUUID(), caller.tenantId(), input.taxId(), input.legalName(),
                    input.tradeName(), input.headOfficeAddress(), input.accountingRequired(), input.specialTaxpayerNumber(),
                    input.withholdingAgentCode(), input.rimpeTaxpayer(), input.environment(), RecordStatus.ACTIVE, now, now));
        } catch (FieldViolation failure) {
            return Uni.createFrom().failure(UseCaseFailure.invalid(failure.field(), failure.getMessage()));
        }
    }

    public Uni<Issuer> get(CallerContext caller, UUID id) {
        require(caller, CallerContext.Permission.READ);
        return repository.findIssuer(caller.tenantId(), id).map(issuer -> issuer.orElseThrow(IssuerService::notFound));
    }

    public Uni<KeysetPage<Issuer>> list(CallerContext caller, RecordStatus status, UUID cursor, int limit) {
        require(caller, CallerContext.Permission.READ);
        KeysetPage.validateLimit(limit);
        return repository.list(caller.tenantId(), status, cursor, limit + 1)
                .map(rows -> KeysetPage.from(rows, limit, Issuer::id));
    }

    public Uni<Issuer> patch(CallerContext caller, UUID id, Patch patch) {
        require(caller, CallerContext.Permission.CONFIGURE);
        return repository.update(caller.tenantId(), id, old -> {
            try {
                return new Issuer(old.id(), old.tenantId(), old.taxId(), patch.legalName().orElse(old.legalName()),
                        patch.tradeName().orElse(old.tradeName()), patch.headOfficeAddress().orElse(old.headOfficeAddress()),
                        patch.accountingRequired().orElse(old.accountingRequired()),
                        patch.specialTaxpayerNumber().orElse(old.specialTaxpayerNumber()),
                        patch.withholdingAgentCode().orElse(old.withholdingAgentCode()),
                        patch.rimpeTaxpayer().orElse(old.rimpeTaxpayer()), patch.environment().orElse(old.environment()),
                        patch.status().orElse(old.status()), old.createdAt(), Instant.now().truncatedTo(ChronoUnit.MICROS));
            } catch (FieldViolation failure) {
                throw UseCaseFailure.invalid(failure.field(), failure.getMessage());
            }
        }).map(issuer -> issuer.orElseThrow(IssuerService::notFound));
    }

    private static UseCaseFailure notFound() {
        return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND, "NOT_FOUND", "The resource was not found.");
    }

    private static void require(CallerContext caller, CallerContext.Permission permission) {
        if (!caller.permits(permission)) throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN, "FORBIDDEN",
                "You do not have permission for this operation.");
    }
}
