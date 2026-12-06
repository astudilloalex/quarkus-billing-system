package com.astudillo.billing.reconciliation.application;

import com.astudillo.billing.job.application.JobClaimHook;
import com.astudillo.billing.job.domain.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;

@ApplicationScoped
public class LookupClaimHook implements JobClaimHook {
    private final LookupProgressRepository progress;
    public LookupClaimHook(LookupProgressRepository progress){this.progress=progress;}
    @Override public JobKind kind(){return JobKind.AUTHORIZATION_LOOKUP;}
    // Only the already-locked lookup job and its progress row are touched here;
    // lookup result/manual operations acquire the document before the lookup job.
    @Override public Uni<Void> onClaim(BillingJob job,Instant now){return progress.claimed(job,now);}
}
