package com.astudillo.billing.issuance.domain;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.shared.domain.DocumentType;
import java.time.Instant;
import java.util.*;

public record IssuanceMetadata(UUID tenantId,UUID documentId,UUID issuerId,DocumentType documentType,UUID certificateId,
                               Instant receptionStartedAt,UUID receptionToken,Phase phase,ReviewReason reviewReason,
                               List<SriMessage> receptionMessages,Instant updatedAt) {
    public enum Phase { NOT_STARTED, MARKED, RECEIVED, RETURNED, UNCERTAIN, LOCAL_FAILURE }
    public enum ReviewReason {
        PREPARATION_UNAVAILABLE, INVALID_XML, SIGNER_UNAVAILABLE, LOCAL_PREPARATION_FAILED,
        ISSUANCE_TECHNICAL_EXHAUSTED, ISSUANCE_TECHNICAL_FAILED,
        RECOVERY_AFTER_MARKER, RECEPTION_UNCERTAIN, RECEPTION_KEY_RECONCILIATION, RECEPTION_UNRECOGNIZED
    }
    public IssuanceMetadata {
        receptionMessages=List.copyOf(receptionMessages);
        if((receptionStartedAt==null)!=(receptionToken==null))throw new IllegalArgumentException("Incomplete reception marker.");
        Objects.requireNonNull(phase);
    }
    public boolean receptionMayHaveStarted(){return receptionStartedAt!=null;}
    public static IssuanceMetadata accepted(UUID tenant,UUID document,UUID issuer,DocumentType type,UUID certificate,Instant now) {
        return new IssuanceMetadata(tenant,document,issuer,type,certificate,null,null,Phase.NOT_STARTED,null,List.of(),now);
    }
}
