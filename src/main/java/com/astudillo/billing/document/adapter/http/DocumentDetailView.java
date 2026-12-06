package com.astudillo.billing.document.adapter.http;

import com.astudillo.billing.document.application.DocumentReadService;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.shared.domain.*;
import java.time.*;
import java.util.*;

public record DocumentDetailView(UUID id,UUID issuerId,UUID establishmentId,UUID emissionPointId,DocumentType documentType,
                                 DocumentState status,SriEnvironment environment,LocalDate issueDate,String sequence,String accessKey,
                                 Instant createdAt,Instant updatedAt,String authorizationNumber,OffsetDateTime authorizedAt,String schemaVersion,
                                 List<String> availableArtifacts,FiscalSnapshot.IssuerSnapshot issuer,Map<String,Object> fiscalData,
                                 List<SriMessage> sriMessages,String reviewReason,LocalCancellation cancellation) {
    static DocumentDetailView from(DocumentReadService.Detail detail){
        var d=detail.summary();
        return new DocumentDetailView(d.id(),d.issuerId(),d.establishmentId(),d.emissionPointId(),d.documentType(),d.status(),
                d.environment(),d.issueDate(),d.sequence(),d.accessKey(),d.createdAt(),d.updatedAt(),d.authorizationNumber(),d.authorizedAt(),
                detail.schemaVersion(),detail.availableArtifacts(),detail.snapshot().issuer(),detail.snapshot().fiscalData(),
                detail.sriMessages(),detail.reviewReason(),detail.cancellation());
    }
}
