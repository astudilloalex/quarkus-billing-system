package com.astudillo.billing.reconciliation.domain;

import java.time.Instant;
import java.util.UUID;

/** Durable polling budget and last classified outcome, independent of reception metadata. */
public record LookupProgress(UUID jobId,UUID tenantId,UUID documentId,Instant startedAt,String requestedBy,
                             Instant lastAttemptAt,int attemptCount,Outcome lastOutcome,Instant updatedAt,boolean resendAvailable,
                             Instant resendStartedAt,int resendAttempt) {
    // A committed recovery permit starts a bounded authorization polling budget of its own.
    public Instant pollStart() { return resendStartedAt == null ? startedAt : resendStartedAt; }
    public int pollAttempts() { return attemptCount - resendAttempt; }

    public enum Outcome {
        QUEUED, PENDING, AUTHORIZED, REJECTED, IDENTITY_MISMATCH, INCOMPLETE_FINAL, CONFLICTING_FINALS,
        UNRECOGNIZED, ARTIFACT_CONFLICT, ATTEMPT_LIMIT, ELAPSED_LIMIT, TRANSPORT_FAILURE, PROTOCOL_FAILURE,
        LOCAL_FAILURE, TECHNICAL_EXHAUSTED
    }
}
