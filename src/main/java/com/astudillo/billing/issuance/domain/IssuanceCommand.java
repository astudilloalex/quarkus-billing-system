package com.astudillo.billing.issuance.domain;

import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import java.time.LocalDate;
import java.util.*;

/** Original normalized business fields only; no server-assigned identity or headers. */
public record IssuanceCommand(UUID issuerId,UUID emissionPointId,DocumentType documentType,LocalDate issueDate,
                              Map<String,Object> businessData) {
    public IssuanceCommand {
        if(issuerId==null||emissionPointId==null||documentType==null||issueDate==null||businessData==null)
            throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"MALFORMED_REQUEST","Issuer, emission point, issue date and business fields are required.");
        businessData=CommandFingerprint.freeze(businessData);
    }

    public String schemaVersion(){
        return switch(documentType){
            case INVOICE,PURCHASE_SETTLEMENT,CREDIT_NOTE,DISPATCH_GUIDE->"1.1.0";
            case DEBIT_NOTE->"1.0.0";
            case WITHHOLDING_CERTIFICATE->"2.0.0";
        };
    }
}
