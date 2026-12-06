package com.astudillo.billing.reconciliation.domain;

import java.time.Instant;
import java.util.UUID;

/** Durable polling budget and last classified outcome, independent of reception metadata. */
public record LookupProgress(UUID jobId,UUID tenantId,UUID documentId,Instant startedAt,String requestedBy,
                             Instant lastAttemptAt,int attemptCount,Outcome lastOutcome,Instant updatedAt) {
    public enum Outcome {
        QUEUED, PENDING, AUTHORIZED, REJECTED, IDENTITY_MISMATCH, INCOMPLETE_FINAL, CONFLICTING_FINALS,
        UNRECOGNIZED, ARTIFACT_CONFLICT, ATTEMPT_LIMIT, ELAPSED_LIMIT, TRANSPORT_FAILURE, PROTOCOL_FAILURE,
        LOCAL_FAILURE, TECHNICAL_EXHAUSTED
    }
}
