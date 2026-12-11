package com.astudillo.billing.job.application;

import com.astudillo.billing.job.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;

public interface JobRepository {
    /** Enqueue and acceptance must share a caller-owned transaction. */
    Uni<UUID> enqueue(UUID tenant,UUID document,JobKind kind,String businessKey,Instant due);
    /** The claim transaction commits before the subscriber sees the leased work. */
    Uni<List<BillingJob>> claimDue(Set<JobKind> kinds,Instant now,Duration lease,int batch);
    Uni<Optional<BillingJob>> findJob(UUID tenant,UUID id);
    /** Non-locking snapshot of the scoped issuance job history, including outstanding attempts. */
    Uni<Set<JobStatus>> issuanceStatuses(UUID tenant,UUID document);
    /** Lock the scoped original issuance job before the document; a retried document is not locally cancellable. */
    Uni<Optional<BillingJob>> lockIssuanceJob(UUID tenant,UUID document);
    /** Retire a never-claimed issuance job inside the caller-owned cancellation transaction. */
    Uni<Boolean> cancelUnclaimed(BillingJob job);
    /** Requires a matching token and a lease that has not expired, before starting work. */
    Uni<Boolean> isCurrentClaim(BillingJob job,Instant now);
    /** Lock the current unexpired claim in the caller transaction using the kind-specific lock order. */
    Uni<Boolean> lockCurrentClaim(BillingJob job,Instant now);
    /** Lock a still-owned claim for result application, even if its lease expired. */
    Uni<Boolean> lockOwnedClaim(BillingJob job);
    /**
     * Finalization compares the claim token atomically, even after lease expiry.
     * False means another owner or a terminal state won; callers must not retry
     * the old result with a new token.
     */
    Uni<Boolean> complete(BillingJob claim,Instant now);
    Uni<Boolean> defer(BillingJob claim,Instant now,Instant nextDue);
    Uni<Boolean> fail(BillingJob claim,Instant now,FailureCategory category,boolean retryable,RetryPolicy retry);
}
