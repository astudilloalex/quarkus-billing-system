package com.astudillo.billing.job.adapter.scheduler;

import com.astudillo.billing.job.application.*;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;

@ApplicationScoped
public class JobScheduler {
    private final JobRunner runner;
    private final Instance<JobHandler> handlers;
    public JobScheduler(JobRunner runner,Instance<JobHandler> handlers) {this.runner=runner;this.handlers=handlers;}

    @Scheduled(every="${billing.jobs.tick-interval}",concurrentExecution=Scheduled.ConcurrentExecution.SKIP,
        identity="billing-jobs")
    Uni<Void> tick() {
        return runner.runBatch(handlers.stream().toList());
    }
}
