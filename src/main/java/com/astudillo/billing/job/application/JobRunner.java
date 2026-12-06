package com.astudillo.billing.job.application;

import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.operations.application.OperationsTelemetry;
import com.astudillo.billing.operations.application.OperationsTelemetry.JobOutcome;
import com.astudillo.billing.shared.application.CorrelationProvider;
import jakarta.inject.Inject;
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
    private final OperationsTelemetry telemetry;
    private final CorrelationProvider correlations;

    @Inject
    public JobRunner(JobRepository repository,Clock clock,
            @ConfigProperty(name="billing.jobs.batch-size") int batch,
            @ConfigProperty(name="billing.jobs.lease-duration") Duration lease,
            @ConfigProperty(name="billing.jobs.max-failures") int maxFailures,
            @ConfigProperty(name="billing.jobs.initial-backoff") Duration initialBackoff,
            @ConfigProperty(name="billing.jobs.max-backoff") Duration maxBackoff,
            OperationsTelemetry telemetry,CorrelationProvider correlations) {
        if(batch<1 || batch>1000 || lease.isZero() || lease.isNegative())
            throw new IllegalArgumentException("Invalid job scheduler configuration.");
        this.repository=repository;this.clock=clock;this.batch=batch;this.lease=lease;
        this.retry=new RetryPolicy(maxFailures,initialBackoff,maxBackoff);
        this.telemetry=telemetry;this.correlations=correlations;
    }
    /** Explicitly isolated telemetry for existing deterministic unit/adapter tests. */
    public JobRunner(JobRepository repository,Clock clock,int batch,Duration lease,int maxFailures,
                     Duration initialBackoff,Duration maxBackoff){
        this(repository,clock,batch,lease,maxFailures,initialBackoff,maxBackoff,OperationsTelemetry.noop(),CorrelationProvider.isolated());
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
        return correlations.duringJob(job.correlationId(),job.id(),()->repository.isCurrentClaim(job,clock.instant()).chain(current -> {
            if(!current){telemetry.jobResult(job,JobOutcome.SKIPPED);return Uni.createFrom().item(Disposition.SKIPPED);}
            telemetry.jobStarted(job);
            // No database transaction surrounds execution. Handler must check domain state before external effects.
            return Uni.createFrom().deferred(() -> handler.handle(job))
                .onFailure().recoverWithItem(new JobHandler.Failed(FailureCategory.HANDLER_FAILURE,true))
                .chain(result -> {
                    Instant now=clock.instant();
                    if(result instanceof JobHandler.LostOwnership){
                        telemetry.jobResult(job,JobOutcome.LOST);return Uni.createFrom().item(Disposition.LOST);
                    }
                    Uni<Boolean> update=switch(result) {
                        case JobHandler.Completed ignored -> repository.complete(job,now);
                        case JobHandler.Deferred deferred -> repository.defer(job,now,deferred.due());
                        case JobHandler.Failed failed -> repository.fail(job,now,failed.category(),failed.retryable(),retry);
                        case JobHandler.LostOwnership ignored -> throw new IllegalStateException();
                    };
                    return update.map(finalized -> {
                        JobOutcome outcome=!finalized?JobOutcome.LOST:switch(result){
                            case JobHandler.Completed ignored->JobOutcome.COMPLETED;
                            case JobHandler.Deferred ignored->JobOutcome.DEFERRED;
                            case JobHandler.Failed failed->failed.retryable()?JobOutcome.RETRYABLE_FAILURE:JobOutcome.TERMINAL_FAILURE;
                            case JobHandler.LostOwnership ignored->JobOutcome.LOST;
                        };
                        telemetry.jobResult(job,outcome);
                        return finalized?Disposition.FINALIZED:Disposition.LOST;
                    });
                });
        }).onFailure().invoke(failure->telemetry.jobResult(job,JobOutcome.INFRASTRUCTURE_FAILURE)));
    }
}
