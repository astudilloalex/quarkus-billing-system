package com.astudillo.billing.issuer.adapter.http;

import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.shared.domain.RecordStatus;
import com.astudillo.billing.shared.domain.SriEnvironment;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record IssuerView(UUID id, UUID tenantId, String taxId, String legalName, @Schema(nullable = true) String tradeName,
                         String headOfficeAddress, boolean accountingRequired, @Schema(nullable = true) String specialTaxpayerNumber,
                         @Schema(nullable = true) String withholdingAgentCode, boolean rimpeTaxpayer, SriEnvironment environment,
                         RecordStatus status, Instant createdAt, Instant updatedAt, boolean isdWithholdingAgent) {
    static IssuerView from(Issuer issuer) {
        return new IssuerView(issuer.id(), issuer.tenantId(), issuer.taxId(), issuer.legalName(), issuer.tradeName(),
                issuer.headOfficeAddress(), issuer.accountingRequired(), issuer.specialTaxpayerNumber(),
                issuer.withholdingAgentCode(), issuer.rimpeTaxpayer(), issuer.environment(), issuer.status(),
                issuer.createdAt(), issuer.updatedAt(), issuer.isdWithholdingAgent());
    }
}
