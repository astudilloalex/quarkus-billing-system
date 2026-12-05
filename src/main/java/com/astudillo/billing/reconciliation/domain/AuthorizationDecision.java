package com.astudillo.billing.reconciliation.domain;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.job.domain.FailureCategory;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway.*;
import java.util.*;
import static com.astudillo.billing.reconciliation.domain.LookupProgress.Outcome.*;

/** Classifies every record; never selects an arbitrary first SRI response. */
public final class AuthorizationDecision {
    private AuthorizationDecision(){}
    public sealed interface Result permits Final,Pending,Review,Technical {}
    public record Final(boolean authorized,AuthorizationRecord record) implements Result {}
    public record Pending(List<SriMessage> messages) implements Result {
        public Pending {messages=List.copyOf(messages);}
    }
    public record Review(LookupProgress.Outcome reason,List<SriMessage> messages) implements Result {
        public Review {messages=List.copyOf(messages);}
    }
    public record Technical(LookupProgress.Outcome reason,FailureCategory category,boolean retryable) implements Result {}

    public static Result classify(String key,SriEnvironment environment,AuthorizationOutcome outcome) {
        if(outcome instanceof Failure failure)return technical(failure);
        var reply=(AuthorizationReply)outcome;
        var messages=reply.records().stream().flatMap(r->r.messages().stream()).distinct().toList();
        if(!key.equals(reply.requestedKey()) || !key.equals(reply.queriedKey()))
            return new Review(IDENTITY_MISMATCH,messages);
        if(reply.reportedCount()!=reply.records().size())
            return new Technical(PROTOCOL_FAILURE,FailureCategory.PROTOCOL,true);
        AuthorizationRecord selected=null;
        for(var record:reply.records()){
            // A provided conflicting identity is never ignored, even in a non-final record.
            if(record.environment()!=null&&record.environment()!=environment ||
                    present(record.originalEnvironment())&&record.environment()==null ||
                    record.receiptIdentity()!=null&&(!key.equals(record.receiptIdentity().accessKey())||
                            !environment.code().equals(record.receiptIdentity().environmentCode())) ||
                    present(record.number())&&!key.equals(record.number()))
                return new Review(IDENTITY_MISMATCH,messages);
            if(record.status()==AuthorizationStatus.UNKNOWN)return new Review(UNRECOGNIZED,messages);
            if(record.status()==AuthorizationStatus.PENDING){
                if(present(record.embeddedReceipt())&&record.receiptIdentity()==null)
                    return new Review(IDENTITY_MISMATCH,messages);
                continue;
            }
            // A final decision must be correlated to the embedded fiscal receipt,
            // not merely the SOAP request or an echoed access key.
            if(record.environment()!=environment||record.receiptIdentity()==null||!present(record.embeddedReceipt())||
                    record.authorizationElement().length==0)
                return new Review(INCOMPLETE_FINAL,messages);
            if(record.status()==AuthorizationStatus.AUTHORIZED&&
                    (!key.equals(record.number())||record.authorizedAt()==null))
                return new Review(INCOMPLETE_FINAL,messages);
            if(selected==null)selected=record;
            else if(!equivalent(selected,record))return new Review(CONFLICTING_FINALS,messages);
        }
        return selected==null?new Pending(messages):new Final(selected.status()==AuthorizationStatus.AUTHORIZED,selected);
    }

    private static boolean present(String value){return value!=null&&!value.isBlank();}
    private static boolean equivalent(AuthorizationRecord a,AuthorizationRecord b){
        // Compare returned material, not serializer namespace/attribute formatting.
        return a.status()==b.status()&&Objects.equals(a.originalStatus(),b.originalStatus())&&
                Objects.equals(a.number(),b.number())&&Objects.equals(a.originalAuthorizationTime(),b.originalAuthorizationTime())&&
                Objects.equals(a.authorizedAt(),b.authorizedAt())&&Objects.equals(a.originalEnvironment(),b.originalEnvironment())&&
                a.environment()==b.environment()&&Objects.equals(a.embeddedReceipt(),b.embeddedReceipt())&&
                Objects.equals(a.receiptIdentity(),b.receiptIdentity())&&a.messages().equals(b.messages());
    }
    private static Technical technical(Failure failure){
        if(failure.operation()!=Operation.AUTHORIZATION)return new Technical(PROTOCOL_FAILURE,FailureCategory.PROTOCOL,true);
        return switch(failure.kind()){
            case INVALID_REQUEST,CONTRACT_UNAVAILABLE -> new Technical(LOCAL_FAILURE,FailureCategory.LOCAL_PREPARATION,false);
            case CONNECT_FAILURE,CONNECT_TIMEOUT,READ_TIMEOUT,TRANSPORT_FAILURE,HTTP_STATUS ->
                    new Technical(TRANSPORT_FAILURE,FailureCategory.TRANSPORT,true);
            case RESPONSE_TOO_LARGE,SOAP_FAULT,MALFORMED_RESPONSE,UNRECOGNIZED_RESPONSE ->
                    new Technical(PROTOCOL_FAILURE,FailureCategory.PROTOCOL,true);
        };
    }
}
