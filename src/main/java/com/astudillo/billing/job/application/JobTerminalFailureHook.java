package com.astudillo.billing.job.application;

import com.astudillo.billing.job.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.function.Supplier;

/** Kind-specific terminal evidence in the SAME transaction as a won token-fenced job update. */
public interface JobTerminalFailureHook {
    JobKind kind();

    /**
     * Acquire any domain locks in the kind's prescribed order before invoking
     * fencedUpdate once; apply accompanying domain changes only if it returns true.
     * Returning a failure rolls back both the job update and domain changes.
     */
    Uni<Boolean> finalizeFailure(BillingJob job,Instant now,JobStatus status,FailureCategory category,
                                 Supplier<Uni<Boolean>> fencedUpdate);
}
