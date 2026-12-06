package com.astudillo.billing.operations.adapter;

import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.operations.application.OperationsTelemetry;
import com.astudillo.billing.shared.adapter.observability.CorrelationContext;
import com.astudillo.billing.sri.application.SriGateway;
import io.micrometer.core.instrument.*;
import io.quarkus.runtime.Startup;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Startup @ApplicationScoped
public class MicrometerBillingTelemetry implements OperationsTelemetry {
    private static final Logger LOG=Logger.getLogger("billing.operations");
    private static final Set<String> REPLY_OUTCOMES=Set.of("RECEIVED","RETURNED","AUTHORIZATION_REPLY","AUTHORIZATION_PENDING","INTERNAL_FAILURE");
    private final MeterRegistry registry;
    private final Map<JobKind,AtomicLong> waiting=new EnumMap<>(JobKind.class);
    private final AtomicInteger queueAvailable=new AtomicInteger();
    public MicrometerBillingTelemetry(MeterRegistry registry){
        this.registry=registry;
        for(var kind:JobKind.values()){
            var value=new AtomicLong();waiting.put(kind,value);
            Gauge.builder("billing.jobs.waiting",value,AtomicLong::doubleValue).tag("job_kind",tag(kind))
                    .description("Durable jobs with QUEUED status").register(registry);
        }
        Gauge.builder("billing.queue.sample.available",queueAvailable,AtomicInteger::doubleValue)
                .description("One when the last queue sample succeeded").register(registry);
    }
    @Override public void jobStarted(BillingJob job){
        LOG.infof("event=JOB_ATTEMPT correlation_id=%s job_id=%s job_kind=%s attempt=%d",
                job.correlationId(),job.id(),job.kind(),job.attemptCount());
    }
    @Override public void jobResult(BillingJob job,JobOutcome outcome){
        registry.counter("billing.job.attempts","job_kind",tag(job.kind()),"outcome",tag(outcome)).increment();
        LOG.infof("event=JOB_OUTCOME correlation_id=%s job_id=%s job_kind=%s outcome=%s",
                job.correlationId(),job.id(),job.kind(),outcome);
    }
    @Override public void sriResult(SriGateway.Operation operation,String outcome,Duration duration){
        // Only fixed protocol/transport categories are accepted as labels and logs.
        String safe=REPLY_OUTCOMES.contains(outcome)||Arrays.stream(SriGateway.FailureKind.values()).anyMatch(value->value.name().equals(outcome))
                ?outcome:"INTERNAL_FAILURE";
        String op=tag(operation),result=safe.toLowerCase(Locale.ROOT);
        registry.counter("billing.sri.outcomes","operation",op,"outcome",result).increment();
        registry.timer("billing.sri.duration","operation",op,"outcome",result).record(duration);
        LOG.infof("event=SRI_OUTCOME correlation_id=%s job_id=%s operation=%s outcome=%s duration_ms=%d",
                CorrelationContext.current(),CorrelationContext.job(),operation,safe,duration.toMillis());
    }
    public void queueSample(Map<JobKind,Long> counts){
        waiting.forEach((kind,value)->value.set(counts.getOrDefault(kind,0L)));queueAvailable.set(1);
    }
    public void queueUnavailable(){queueAvailable.set(0);}
    private static String tag(Enum<?> value){return value.name().toLowerCase(Locale.ROOT);}
}
