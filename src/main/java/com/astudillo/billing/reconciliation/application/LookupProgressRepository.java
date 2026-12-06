package com.astudillo.billing.reconciliation.application;

import com.astudillo.billing.job.domain.BillingJob;
import com.astudillo.billing.reconciliation.domain.LookupProgress;
import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.*;

public interface LookupProgressRepository {
    /** Caller owns the lookup job row. Coalescing never resets the original budget. */
    Uni<Void> ensure(BillingJob job,String actor,Instant now);
    /** Executed inside the claim transaction, with a durable monotonically increasing attempt count. */
    Uni<Void> claimed(BillingJob job,Instant now);
    Uni<Optional<LookupProgress>> find(UUID tenant,UUID document,UUID job);
    Uni<Optional<LookupProgress>> latest(UUID tenant,UUID document);
    Uni<Optional<LookupProgress>> latestReview(UUID tenant,UUID document);
    /** Caller owns the lookup job and document; update only the current attempt. */
    Uni<Void> record(BillingJob job,LookupProgress.Outcome outcome,Instant now);
}
