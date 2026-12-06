package com.astudillo.billing.issuance.adapter.scheduler;

import com.astudillo.billing.issuance.application.*;
import com.astudillo.billing.job.application.JobHandler;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.sri.application.SriGateway;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;

@ApplicationScoped
public class IssuanceJobHandler implements JobHandler {
    private final IssuanceCoordinator coordinator;
    private final Instance<IssuancePreparation> preparations;
    private final SriGateway gateway;
    public IssuanceJobHandler(IssuanceCoordinator coordinator,Instance<IssuancePreparation> preparations,SriGateway gateway){
        this.coordinator=coordinator;this.preparations=preparations;this.gateway=gateway;
    }
    @Override public JobKind kind(){return JobKind.ISSUANCE;}
    @Override public Uni<Result> handle(BillingJob job){
        var preparation=preparations.isResolvable()?preparations.get():null;
        return new IssuanceWorker(coordinator,preparation,gateway).handle(job);
    }
}
