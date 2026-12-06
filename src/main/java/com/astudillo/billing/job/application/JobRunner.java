package com.astudillo.billing.job.application;

import com.astudillo.billing.job.domain.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.time.*;
import java.util.*;

@ApplicationScoped
public class JobRunner {
    private final JobRepository repository;
    private final Clock clock;
    private final int batch;
    private final Duration lease;
    private final RetryPolicy retry;

    public JobRunner(JobRepository repository,Clock clock,
            @ConfigProperty(name="billing.jobs.batch-size") int batch,
            @ConfigProperty(name="billing.jobs.lease-duration") Duration lease,
            @ConfigProperty(name="billing.jobs.max-failures") int maxFailures,
            @ConfigProperty(name="billing.jobs.initial-backoff") Duration initialBackoff,
            @ConfigProperty(name="billing.jobs.max-backoff") Duration maxBackoff) {
        if(batch<1 || batch>1000 || lease.isZero() || lease.isNegative())
            throw new IllegalArgumentException("Invalid job scheduler configuration.");
        this.repository=repository;this.clock=clock;this.batch=batch;this.lease=lease;
        this.retry=new RetryPolicy(maxFailures,initialBackoff,maxBackoff);
    }

    public record BatchResult(int claimed,int finalized,int skippedBeforeStart,int lostAtFinalization) {
        private BatchResult add(Disposition disposition) {
            return switch(disposition) {
                case FINALIZED -> new BatchResult(claimed,finalized+1,skippedBeforeStart,lostAtFinalization);
                case SKIPPED -> new BatchResult(claimed,finalized,skippedBeforeStart+1,lostAtFinalization);
                case LOST -> new BatchResult(claimed,finalized,skippedBeforeStart,lostAtFinalization+1);
            };
        }
    }
    private enum Disposition { FINALIZED, SKIPPED, LOST }

    public Uni<BatchResult> runBatch(Collection<JobHandler> available) {
        Map<JobKind,JobHandler> handlers=new EnumMap<>(JobKind.class);
        for(var handler:available) {
            if(handlers.put(handler.kind(),handler)!=null) throw new IllegalStateException("Duplicate job handler.");
        }
        if(handlers.isEmpty()) return Uni.createFrom().item(new BatchResult(0,0,0,0));
        // This is invoked outside a transaction. The repository's short claim transaction commits before dispatch.
        return repository.claimDue(handlers.keySet(),clock.instant(),lease,batch).chain(jobs -> {
            Uni<BatchResult> work=Uni.createFrom().item(new BatchResult(jobs.size(),0,0,0));
            for(var job:jobs) work=work.chain(summary -> run(job,handlers.get(job.kind())).map(summary::add));
            return work;
        });
    }

    private Uni<Disposition> run(BillingJob job,JobHandler handler) {
        return repository.isCurrentClaim(job,clock.instant()).chain(current -> {
            if(!current) return Uni.createFrom().item(Disposition.SKIPPED);
            // No database transaction surrounds execution. Handler must check domain state before external effects.
            return Uni.createFrom().deferred(() -> handler.handle(job))
                .onFailure().recoverWithItem(new JobHandler.Failed(FailureCategory.HANDLER_FAILURE,true))
                .chain(result -> {
                    Instant now=clock.instant();
                    if(result instanceof JobHandler.LostOwnership)
                        return Uni.createFrom().item(Disposition.LOST);
                    Uni<Boolean> update=switch(result) {
                        case JobHandler.Completed ignored -> repository.complete(job,now);
                        case JobHandler.Deferred deferred -> repository.defer(job,now,deferred.due());
                        case JobHandler.Failed failed -> repository.fail(job,now,failed.category(),failed.retryable(),retry);
                        case JobHandler.LostOwnership ignored -> throw new IllegalStateException();
                    };
                    return update.map(finalized -> finalized ? Disposition.FINALIZED : Disposition.LOST);
                });
        });
    }
}
