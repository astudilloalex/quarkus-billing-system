package com.astudillo.billing.document.application;

import com.astudillo.billing.document.domain.DocumentState;

import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import java.time.*;
import java.util.UUID;

public record DocumentSearch(UUID issuerId,UUID establishmentId,UUID emissionPointId,DocumentType documentType,
                             DocumentState status,String accessKey,LocalDate issuedFrom,LocalDate issuedTo,
                             String counterpartyIdentification,Cursor after,int limit) {
    public record Cursor(Instant createdAt,UUID id){}
    public DocumentSearch {
        if(limit<1||limit>100)throw UseCaseFailure.invalid("limit","Limit must be between 1 and 100.");
        if(issuedFrom!=null&&issuedTo!=null&&issuedFrom.isAfter(issuedTo))
            throw UseCaseFailure.invalid("issuedTo","Issued-to date cannot precede issued-from date.");
        if(accessKey!=null&&!accessKey.matches("[0-9]{49}"))throw UseCaseFailure.invalid("accessKey","Exactly 49 ASCII digits are required.");
        if(counterpartyIdentification!=null&&(counterpartyIdentification.isBlank()||
                counterpartyIdentification.codePointCount(0,counterpartyIdentification.length())>20))
            throw UseCaseFailure.invalid("counterpartyIdentification","A nonblank identification of at most 20 characters is required.");
    }
}
