package com.astudillo.billing.issuance.application;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.issuance.domain.IssuanceMetadata;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.*;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.*;

public interface IssuanceRepository {
    record KeyRecord(UUID documentId,String fingerprint) {}
    record Reservation(boolean created,KeyRecord key) {}

    Uni<Optional<KeyRecord>> findKey(UUID tenant,UUID issuer,DocumentType type,String keyDigest);
    /** Insert in the caller transaction, before number allocation. The document FK is deferred. */
    Uni<Reservation> reserve(UUID tenant,UUID issuer,DocumentType type,String keyDigest,String fingerprint,UUID candidate,Instant now);
    Uni<Void> insertMetadata(IssuanceMetadata metadata);
    Uni<Optional<IssuanceMetadata>> findMetadata(UUID tenant,UUID document);
    Uni<Optional<IssuanceMetadata>> lockMetadata(UUID tenant,UUID document);
    /** Caller owns the claim/document locks; the marker is written once. */
    Uni<Boolean> markReception(UUID tenant,UUID document,UUID token,Instant now);
    Uni<Boolean> recordOutcome(UUID tenant,UUID document,UUID expectedReceptionToken,Phase phase,ReviewReason reason,
                               List<SriMessage> messages,Instant now);
    /** Reset only local preparation state, never a reception marker or the pinned certificate. */
    Uni<Boolean> prepareRetry(UUID tenant,UUID document,Instant now);
}
