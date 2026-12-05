package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.shared.domain.*;
import java.time.*;
import java.util.UUID;

/** HQL constructor projection preserves the original authorization offset. */
public record DocumentSummaryRow(UUID id,UUID issuerId,UUID establishmentId,UUID emissionPointId,
                                  DocumentType documentType,DocumentState status,SriEnvironment environment,
                                  LocalDate issueDate,String sequence,String accessKey,Instant acceptedAt,Instant updatedAt,
                                  String authorizationNumber,Instant authorizationAt,Integer authorizationOffsetSeconds) {
    DocumentSummary toDomain(){
        return new DocumentSummary(id,issuerId,establishmentId,emissionPointId,documentType,status,environment,issueDate,
                sequence,accessKey,acceptedAt,updatedAt,authorizationNumber,
                authorizationAt==null?null:authorizationAt.atOffset(ZoneOffset.ofTotalSeconds(authorizationOffsetSeconds)));
    }
}
