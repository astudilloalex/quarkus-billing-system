package com.astudillo.billing.numbering.domain;

import com.astudillo.billing.location.domain.EmissionSite;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.shared.domain.SriEnvironment;
import java.util.UUID;

public record FiscalSeries(UUID tenantId, UUID issuerId, UUID establishmentId, UUID emissionPointId,
                           String issuerTaxId, String establishmentCode, String emissionPointCode,
                           DocumentType documentType, SriEnvironment environment) {
    public static final int MAX_SEQUENCE=999_999_999;

    public static FiscalSeries from(EmissionSite site,DocumentType type,SriEnvironment environment) {
        return new FiscalSeries(site.issuer().tenantId(),site.issuer().id(),site.establishment().id(),site.point().id(),
                site.issuer().taxId(),site.establishment().code(),site.point().code(),type,environment);
    }
}
