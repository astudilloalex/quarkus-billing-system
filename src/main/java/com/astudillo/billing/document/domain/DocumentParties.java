package com.astudillo.billing.document.domain;

import com.astudillo.billing.shared.domain.DocumentType;
import java.util.*;

/** Exact, unique counterparty identifiers derived from the immutable typed snapshot. */
public final class DocumentParties {
    private DocumentParties(){}
    public static Set<String> identifications(FiscalDocument document){
        var data=document.snapshot().fiscalData();var result=new LinkedHashSet<String>();
        switch(document.identity().series().documentType()){
            case INVOICE,CREDIT_NOTE,DEBIT_NOTE -> collect(data.get("buyer"),result);
            case PURCHASE_SETTLEMENT -> collect(data.get("supplier"),result);
            case WITHHOLDING_CERTIFICATE -> collect(data.get("withheldParty"),result);
            case DISPATCH_GUIDE -> {
                if(data.get("recipients") instanceof List<?> recipients)recipients.forEach(party->collect(party,result));
            }
        }
        return Collections.unmodifiableSet(result);
    }
    private static void collect(Object value,Set<String> result){
        if(value instanceof Map<?,?> party&&party.get("identificationNumber") instanceof String number&&
                !number.isBlank()&&number.codePointCount(0,number.length())<=20)result.add(number);
    }
}
