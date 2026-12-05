package com.astudillo.billing.reconciliation.application;

import com.astudillo.billing.job.application.JobHandler;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.sri.application.SriGateway;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

/** This handler has no signing, number allocation or reception dependency. */
@ApplicationScoped
public class AuthorizationLookupWorker implements JobHandler {
    private final AuthorizationLookupCoordinator coordinator;
    private final SriGateway gateway;

    public AuthorizationLookupWorker(AuthorizationLookupCoordinator coordinator,SriGateway gateway){
        this.coordinator=coordinator;this.gateway=gateway;
    }

    @Override public JobKind kind(){return JobKind.AUTHORIZATION_LOOKUP;}

    @Override public Uni<Result> handle(BillingJob job){
        return coordinator.begin(job).chain(start->{
            if(start instanceof AuthorizationLookupCoordinator.Stopped stopped)return Uni.createFrom().item(stopped.result());
            var identity=((AuthorizationLookupCoordinator.Ready)start).identity();
            // Read-only SOAP operation, outside all database transactions.
            return coordinator.current(job).chain(current->current?
                    gateway.authorize(identity.series().environment(),identity.accessKey()).chain(response->coordinator.apply(job,response)):
                    Uni.createFrom().item(new LostOwnership()));
        });
    }
}
