package com.astudillo.billing.job.application;

import com.astudillo.billing.job.domain.BillingJob;
import com.astudillo.billing.job.domain.JobKind;
import io.smallrye.mutiny.Uni;
import java.time.Instant;

/** Optional kind-specific state change, executed inside the short claim transaction. */
public interface JobClaimHook {
    JobKind kind();
    Uni<Void> onClaim(BillingJob job,Instant now);
}
