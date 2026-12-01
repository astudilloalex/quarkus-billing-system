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

    public Uni<Void> runBatch(Collection<JobHandler> available) {
        Map<JobKind,JobHandler> handlers=new EnumMap<>(JobKind.class);
        for(var handler:available) {
            if(handlers.put(handler.kind(),handler)!=null) throw new IllegalStateException("Duplicate job handler.");
        }
        if(handlers.isEmpty()) return Uni.createFrom().voidItem();
        // This is invoked outside a transaction. The repository's short claim transaction commits before dispatch.
        return repository.claimDue(handlers.keySet(),clock.instant(),lease,batch).chain(jobs -> {
            Uni<Void> work=Uni.createFrom().voidItem();
            for(var job:jobs) work=work.chain(() -> run(job,handlers.get(job.kind())));
            return work;
        });
    }

    private Uni<Void> run(BillingJob job,JobHandler handler) {
        return repository.isCurrentClaim(job,clock.instant()).chain(current -> {
            if(!current) return Uni.createFrom().voidItem();
            // No database transaction surrounds execution. Handler must check domain state before external effects.
            return Uni.createFrom().deferred(() -> handler.handle(job))
                .onFailure().recoverWithItem(new JobHandler.Failed(FailureCategory.HANDLER_FAILURE,true))
                .chain(result -> {
                    Instant now=clock.instant();
                    return switch(result) {
                        case JobHandler.Completed ignored -> repository.complete(job,now);
                        case JobHandler.Deferred deferred -> repository.defer(job,now,deferred.due());
                        case JobHandler.Failed failed -> repository.fail(job,now,failed.category(),failed.retryable(),retry);
                    };
                }).replaceWithVoid();
        });
    }
}
