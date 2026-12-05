package com.astudillo.billing.sri.application;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.shared.domain.SriEnvironment;
import io.smallrye.mutiny.Uni;
import java.time.OffsetDateTime;
import java.util.List;

/** One network operation per invocation. Call outside an open database transaction. */
public interface SriGateway {
    Uni<ReceptionOutcome> receive(SriEnvironment environment,String accessKey,byte[] signedXml);
    Uni<AuthorizationOutcome> authorize(SriEnvironment environment,String accessKey);

    enum Operation { RECEPTION, AUTHORIZATION }
    enum ReceptionStatus { RECEIVED, RETURNED }
    enum AuthorizationStatus { AUTHORIZED, NOT_AUTHORIZED, PENDING, UNKNOWN }
    enum FailureKind {
        INVALID_REQUEST, CONTRACT_UNAVAILABLE, CONNECT_FAILURE, CONNECT_TIMEOUT, READ_TIMEOUT,
        TRANSPORT_FAILURE, RESPONSE_TOO_LARGE, HTTP_STATUS, SOAP_FAULT, MALFORMED_RESPONSE, UNRECOGNIZED_RESPONSE
    }

    sealed interface ReceptionOutcome permits ReceptionReply, Failure {}
    sealed interface AuthorizationOutcome permits AuthorizationReply, Failure {}

    /**
     * Transport and protocol uncertainty is not a fiscal refusal.
     * receptionMayHaveHappened is never true for a lookup or a local validation
     * failure. A reception caller must not replay a potentially transmitted request.
     */
    record Failure(Operation operation,FailureKind kind,boolean receptionMayHaveHappened,Integer httpStatus,
                   String diagnostic) implements ReceptionOutcome,AuthorizationOutcome {}

    record ReceiptRecord(String accessKey,List<SriMessage> messages) {
        public ReceiptRecord {messages=List.copyOf(messages);}
    }

    record ReceptionReply(String requestedKey,ReceptionStatus status,String originalStatus,
                          List<ReceiptRecord> records) implements ReceptionOutcome {
        public ReceptionReply {records=List.copyOf(records);}
        public List<SriMessage> allMessages(){return records.stream().flatMap(record->record.messages().stream()).toList();}
    }

    /** Header parsed from the literal embedded receipt, not inferred from the requested access key. */
    record ReceiptIdentity(String accessKey,String environmentCode) {}

    record AuthorizationRecord(AuthorizationStatus status,String originalStatus,String number,
                               String originalAuthorizationTime,OffsetDateTime authorizedAt,
                               String originalEnvironment,SriEnvironment environment,
                               String embeddedReceipt,ReceiptIdentity receiptIdentity,
                               List<SriMessage> messages,byte[] authorizationElement) {
        public AuthorizationRecord {
            messages=List.copyOf(messages);
            authorizationElement=authorizationElement.clone();
        }
        @Override public byte[] authorizationElement(){return authorizationElement.clone();}
    }

    /**
     * Preserve every returned record, even if its embedded identity differs.
     * Reconciliation decides whether the result is consistent and final;
     * zero records is pending, not a rejection.
     */
    record AuthorizationReply(String requestedKey,String queriedKey,int reportedCount,
                              List<AuthorizationRecord> records) implements AuthorizationOutcome {
        public AuthorizationReply {records=List.copyOf(records);}
    }
}
