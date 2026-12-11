package com.astudillo.billing.reconciliation.application;

import com.astudillo.billing.document.domain.DocumentIdentity;
import com.astudillo.billing.job.application.JobHandler;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.sri.application.SriGateway;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class AuthorizationLookupWorker implements JobHandler {
    private final AuthorizationLookupCoordinator coordinator;
    private final SriGateway gateway;
    private final ReceptionResubmission resubmission;

    public AuthorizationLookupWorker(AuthorizationLookupCoordinator coordinator, SriGateway gateway, ReceptionResubmission resubmission) {
        this.coordinator = coordinator;
        this.gateway = gateway;
        this.resubmission = resubmission;
    }

    @Override public JobKind kind() { return JobKind.AUTHORIZATION_LOOKUP; }

    @Override public Uni<Result> handle(BillingJob job) {
        return coordinator.begin(job).chain(start -> {
            if (start instanceof AuthorizationLookupCoordinator.Stopped stopped) return Uni.createFrom().item(stopped.result());
            var ready = (AuthorizationLookupCoordinator.Ready) start;
            var identity = ready.identity();
            return coordinator.current(job).chain(current -> {
                if (!current) return Uni.createFrom().item(new LostOwnership());
                return gateway.authorize(identity.series().environment(), identity.accessKey()).chain(reply ->
                        ready.resendAvailable() ? recover(job, identity, reply) : coordinator.apply(job, reply));
            });
        });
    }

    private Uni<Result> recover(BillingJob job, DocumentIdentity identity, SriGateway.AuthorizationOutcome lookup) {
        return resubmission.permit(job, identity, lookup).chain(bytes -> {
            if (bytes.isEmpty()) return coordinator.apply(job, lookup);
            // The separate send permit is already committed. A recovered claim can only poll.
            return coordinator.current(job).chain(current -> {
                if (!current) return Uni.createFrom().item(new LostOwnership());
                return gateway.receive(identity.series().environment(), identity.accessKey(), bytes.get())
                        .chain(receipt -> resubmission.record(job, identity, receipt))
                        .chain(() -> coordinator.apply(job, lookup));
            });
        });
    }
}
