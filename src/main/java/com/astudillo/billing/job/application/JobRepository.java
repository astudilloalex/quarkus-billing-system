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
    Uni<Boolean> isCurrentClaim(BillingJob job,Instant now);
    Uni<Boolean> complete(BillingJob claim,Instant now);
    Uni<Boolean> defer(BillingJob claim,Instant now,Instant nextDue);
    Uni<Boolean> fail(BillingJob claim,Instant now,FailureCategory category,boolean retryable,RetryPolicy retry);
}
