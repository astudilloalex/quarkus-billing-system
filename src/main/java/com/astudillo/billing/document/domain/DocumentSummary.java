package com.astudillo.billing.document.domain;

import com.astudillo.billing.shared.domain.*;
import java.time.*;
import java.util.UUID;

/** Scalar read projection; list queries need not materialize fiscal snapshots or artifact contents. */
public record DocumentSummary(UUID id,UUID issuerId,UUID establishmentId,UUID emissionPointId,DocumentType documentType,
                              DocumentState status,SriEnvironment environment,LocalDate issueDate,String sequence,String accessKey,
                              Instant createdAt,Instant updatedAt,String authorizationNumber,OffsetDateTime authorizedAt) {
    public static DocumentSummary from(FiscalDocument document){
        var identity=document.identity();var series=identity.series();var authorization=document.authorization();
        return new DocumentSummary(identity.id(),series.issuerId(),series.establishmentId(),series.emissionPointId(),
                series.documentType(),document.state(),series.environment(),identity.issueDate(),identity.sequence(),identity.accessKey(),
                document.acceptedAt(),document.updatedAt(),authorization==null?null:authorization.number(),authorization==null?null:authorization.date());
    }
}
