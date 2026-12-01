package com.astudillo.billing.location.domain;

import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.shared.domain.RecordStatus;

public record EmissionSite(Issuer issuer, Establishment establishment, EmissionPoint point) {
    public boolean eligible() {
        return issuer.status() == RecordStatus.ACTIVE && establishment.status() == RecordStatus.ACTIVE
                && point.status() == RecordStatus.ACTIVE;
    }
}
