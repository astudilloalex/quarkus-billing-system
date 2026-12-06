package com.astudillo.billing.fiscal.domain;

import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.shared.domain.FieldViolation;
import java.math.BigDecimal;

public final class FiscalIdentification {
    private FiscalIdentification() {}
    public enum Party { BUYER, WITHHELD_PARTY, CARRIER, RECIPIENT, SUPPLIER }
    public record Identification(String typeCode,String number) {}

    public static Identification validate(String code,String number,DocumentType document,Party party,String field) {
        if(code==null) throw error(field+".identificationTypeCode","Identification type is required.");
        String path=field+".identificationNumber";
        if(number==null || number.isBlank()) throw error(path,"Identification number is required.");
        switch(code) {
            case "04" -> { if(!number.matches("[0-9]{13}")) throw error(path,"RUC must contain exactly 13 ASCII digits."); }
            case "05" -> { if(!number.matches("[0-9]{10}")) throw error(path,"National ID must contain exactly 10 ASCII digits."); }
            case "06", "08" -> {
                if(party==Party.CARRIER && code.equals("08")) throw error(field+".identificationTypeCode","Foreign ID is not supported for a carrier.");
                int min=document==DocumentType.DISPATCH_GUIDE && (party==Party.CARRIER||party==Party.RECIPIENT)?10:1;
                int max=party==Party.CARRIER?13:20;
                if(!number.matches("[A-Za-z0-9]{"+min+","+max+"}"))
                    throw error(path,"Identification must contain "+min+" to "+max+" alphanumeric characters.");
            }
            case "07" -> {
                if(document!=DocumentType.INVOICE || party!=Party.BUYER)
                    throw error(field+".identificationTypeCode","Final consumer is not permitted for this party and document type.");
                if(!number.equals("9999999999999")) throw error(path,"Final consumer identification must be 9999999999999.");
            }
            default -> throw error(field+".identificationTypeCode","Unknown identification type.");
        }
        return new Identification(code,number);
    }

    public static void validateFinalConsumerTotal(Identification buyer,BigDecimal total,String field) {
        if(buyer.typeCode().equals("07") && total.compareTo(new BigDecimal("50.00"))>0)
            throw error(field+".identificationTypeCode","An invoice over USD 50 requires identified buyer details.");
    }

    private static FieldViolation error(String field,String message) { return new FieldViolation(field,message); }
}
