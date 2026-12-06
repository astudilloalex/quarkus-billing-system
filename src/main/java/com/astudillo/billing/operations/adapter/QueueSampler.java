package com.astudillo.billing.operations.adapter;

import com.astudillo.billing.job.domain.JobKind;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.pgclient.PgPool;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.EnumMap;

@ApplicationScoped
public class QueueSampler {
    private final PgPool pool;private final MicrometerBillingTelemetry telemetry;
    public QueueSampler(PgPool pool,MicrometerBillingTelemetry telemetry){this.pool=pool;this.telemetry=telemetry;}
    @Scheduled(every="5s",identity="billing-queue-sample",concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    public Uni<Void> refresh(){
        return pool.query("select kind,count(*) as waiting from billing.billing_jobs where status='QUEUED' group by kind").execute()
                .ifNoItem().after(Duration.ofSeconds(2)).fail()
                .invoke(rows->{
                    var counts=new EnumMap<JobKind,Long>(JobKind.class);
                    for(var row:rows)counts.put(JobKind.valueOf(row.getString("kind")),row.getLong("waiting"));
                    telemetry.queueSample(counts);
                }).onFailure().invoke(failure->telemetry.queueUnavailable())
                .onFailure().recoverWithNull().replaceWithVoid();
    }
}
