package com.astudillo.billing.document.adapter.http;

import com.astudillo.billing.document.application.DocumentSearch;
import com.astudillo.billing.document.domain.DocumentState;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import java.time.*;
import java.util.UUID;

final class DocumentSearchInputs {
    private DocumentSearchInputs(){}
    static DocumentSearch read(String issuer,String establishment,String point,String type,String status,String key,
                               String issuedFrom,String issuedTo,String counterparty,String cursor,String limit){
        int count;
        try{count=Integer.parseInt(limit);}
        catch(RuntimeException invalid){throw UseCaseFailure.invalid("limit","Limit must be an integer from 1 to 100.");}
        return new DocumentSearch(uuid(issuer,"issuerId"),uuid(establishment,"establishmentId"),uuid(point,"emissionPointId"),
                choice(type,DocumentType.class,"documentType"),choice(status,DocumentState.class,"status"),key,
                date(issuedFrom,"issuedFrom"),date(issuedTo,"issuedTo"),counterparty,DocumentCursor.decode(cursor),count);
    }
    private static UUID uuid(String value,String field){return value==null?null:HttpInputs.uuid(value,field);}
    private static <E extends Enum<E>> E choice(String value,Class<E> type,String field){
        if(value==null)return null;
        try{return Enum.valueOf(type,value);}catch(IllegalArgumentException invalid){throw UseCaseFailure.invalid(field,"Unsupported filter value.");}
    }
    private static LocalDate date(String value,String field){
        if(value==null)return null;
        try{
            if(!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw new DateTimeException("format");
            var result=LocalDate.parse(value);if(result.getYear()<1)throw new DateTimeException("year");
            return result;
        }catch(DateTimeException invalid){throw UseCaseFailure.invalid(field,"A valid ISO calendar date is required.");}
    }
}
