package com.astudillo.billing.document.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record FiscalDocument(DocumentIdentity identity,FiscalSnapshot snapshot,DocumentState state,long version,
                             Instant acceptedAt,Instant updatedAt,List<SriMessage> sriMessages,
                             AuthorizationEvidence authorization) {
    public FiscalDocument {
        Objects.requireNonNull(identity); Objects.requireNonNull(snapshot); Objects.requireNonNull(state);
        Objects.requireNonNull(acceptedAt); Objects.requireNonNull(updatedAt);
        if(version<0 || (state==DocumentState.AUTHORIZED)!=(authorization!=null))
            throw new IllegalArgumentException("Inconsistent document state.");
        var series=identity.series();
        if(!series.issuerTaxId().equals(snapshot.issuer().taxId()) ||
                !series.establishmentCode().equals(snapshot.issuer().establishmentCode()) ||
                !series.emissionPointCode().equals(snapshot.issuer().emissionPointCode()))
            throw new IllegalArgumentException("Snapshot and fiscal identity disagree.");
        sriMessages=List.copyOf(sriMessages);
    }

    public static FiscalDocument accepted(DocumentIdentity identity,FiscalSnapshot snapshot,Instant at) {
        return new FiscalDocument(identity,snapshot,DocumentState.QUEUED,0,at,at,List.of(),null);
    }
}
