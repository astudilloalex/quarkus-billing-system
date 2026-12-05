package com.astudillo.billing.operations.application;

import com.astudillo.billing.job.domain.BillingJob;
import com.astudillo.billing.sri.application.SriGateway;
import java.time.Duration;

public interface OperationsTelemetry {
    enum JobOutcome { COMPLETED,DEFERRED,RETRYABLE_FAILURE,TERMINAL_FAILURE,LOST,SKIPPED,INFRASTRUCTURE_FAILURE }
    void jobStarted(BillingJob job);
    void jobResult(BillingJob job,JobOutcome outcome);
    void sriResult(SriGateway.Operation operation,String outcome,Duration duration);
    static OperationsTelemetry noop(){
        return new OperationsTelemetry(){
            @Override public void jobStarted(BillingJob job){}
            @Override public void jobResult(BillingJob job,JobOutcome outcome){}
            @Override public void sriResult(SriGateway.Operation operation,String outcome,Duration duration){}
        };
    }
}
