package com.astudillo.billing.issuance.application;

import com.astudillo.billing.artifact.domain.ArtifactKind;
import com.astudillo.billing.document.domain.DocumentState;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.Phase;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.ReviewReason;
import com.astudillo.billing.job.application.JobHandler;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.sri.application.SriGateway;
import io.smallrye.mutiny.Uni;
import java.util.Optional;

/** Orchestrates local preparation and at most one durably authorized reception call. */
public final class IssuanceWorker implements JobHandler {
    private final IssuanceCoordinator coordinator;
    private final IssuancePreparation preparation;
    private final SriGateway gateway;

    public IssuanceWorker(IssuanceCoordinator coordinator,IssuancePreparation preparation,SriGateway gateway){
        this.coordinator=coordinator;this.preparation=preparation;this.gateway=gateway;
    }
    @Override public JobKind kind(){return JobKind.ISSUANCE;}

    @Override public Uni<Result> handle(BillingJob job){
        return coordinator.load(job).chain(found->{
            if(found.isEmpty()||found.get().document().state().terminal())return completed();
            var work=found.get();
            if(work.metadata().receptionMayHaveStarted())return recover(job);
            if(work.metadata().phase()==Phase.LOCAL_FAILURE&&work.document().state()==DocumentState.REVIEW_REQUIRED)
                return completed();
            if(work.document().state()!=DocumentState.PROCESSING)return lost();
            if(preparation==null)return failedLocally(job,ReviewReason.PREPARATION_UNAVAILABLE);
            return preparedBytes(job,work).chain(signed->{
                if(signed.isEmpty())return lost();
                return coordinator.authorizeSend(job).chain(permit->switch(permit.kind()){
                    case NO_OWNER->lost();
                    case NOT_ELIGIBLE->completed();
                    case ALREADY_MARKED->recover(job);
                    case SEND->send(job,work,permit.signedBytes());
                });
            }).onFailure(IssuancePreparation.Failure.class).recoverWithUni(failure->
                    failedLocally(job,((IssuancePreparation.Failure)failure).reason()));
        });
    }

    private Uni<Optional<byte[]>> preparedBytes(BillingJob job,IssuanceCoordinator.Work work){
        var document=work.document();
        return coordinator.artifact(job,ArtifactKind.SIGNED_XML).chain(existing->{
            if(existing.isPresent())return preparation.validateSigned(document,existing.get()).replaceWith(existing);
            return coordinator.artifact(job,ArtifactKind.UNSIGNED_XML).chain(unsigned->unsigned.isPresent()?
                    Uni.createFrom().item(unsigned):preparation.unsigned(document).chain(bytes->
                            coordinator.storePrepared(job,ArtifactKind.UNSIGNED_XML,bytes)))
                    .chain(unsigned->{
                        if(unsigned.isEmpty())return Uni.createFrom().item(Optional.empty());
                        return coordinator.current(job).chain(current->{
                            if(!current)return Uni.createFrom().item(Optional.empty());
                            return preparation.sign(document,work.metadata().certificateId(),unsigned.get())
                                    .chain(bytes->preparation.validateSigned(document,bytes).replaceWith(bytes))
                                    .chain(bytes->coordinator.storePrepared(job,ArtifactKind.SIGNED_XML,bytes));
                        });
                    });
        });
    }

    private Uni<Result> send(BillingJob job,IssuanceCoordinator.Work work,byte[] signed){
        // Permission has committed. If the claim expired in the meantime,
        // do not initiate the call; recovery sees the marker as uncertain.
        return coordinator.current(job).chain(current->{
            if(!current)return lost();
            var identity=work.document().identity();
            // No retry or resubscription is applied around this call.
            return gateway.receive(identity.series().environment(),identity.accessKey(),signed)
                    .chain(response->coordinator.applyReception(job,response))
                    .map(recorded->recorded?(Result)new Completed():new LostOwnership());
        });
    }

    private Uni<Result> recover(BillingJob job){
        return coordinator.recoverMarked(job).map(recorded->recorded?(Result)new Completed():new LostOwnership());
    }
    private Uni<Result> failedLocally(BillingJob job,ReviewReason reason){
        return coordinator.localFailure(job,reason).map(recorded->recorded?(Result)new Completed():new LostOwnership());
    }
    private static Uni<Result> completed(){return Uni.createFrom().item(new Completed());}
    private static Uni<Result> lost(){return Uni.createFrom().item(new LostOwnership());}
}
