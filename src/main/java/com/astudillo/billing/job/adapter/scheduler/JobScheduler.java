package com.astudillo.billing.job.adapter.scheduler;

import com.astudillo.billing.job.application.*;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.event.Observes;
import io.quarkus.runtime.ShutdownEvent;
import org.jboss.logging.Logger;

@ApplicationScoped
public class JobScheduler {
    private static final Logger LOG=Logger.getLogger(JobScheduler.class);
    private volatile boolean stopping;
    private final JobRunner runner;
    private final Instance<JobHandler> handlers;
    public JobScheduler(JobRunner runner,Instance<JobHandler> handlers) {this.runner=runner;this.handlers=handlers;}

    @Scheduled(every="${billing.jobs.tick-interval}",concurrentExecution=Scheduled.ConcurrentExecution.SKIP,
        identity="billing-jobs")
    Uni<Void> tick() {
        if(stopping)return Uni.createFrom().voidItem();
        return runner.runBatch(handlers.stream().toList()).invoke(result -> {
            if(result.skippedBeforeStart()>0 || result.lostAtFinalization()>0) {
                LOG.warnf("Job batch ownership changes: skipped before start=%d, result superseded=%d",
                    result.skippedBeforeStart(),result.lostAtFinalization());
            }
        }).replaceWithVoid();
    }
    void stop(@Observes ShutdownEvent ignored){stopping=true;}
}
