package com.astudillo.billing.issuance.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.*;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.domain.*;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.*;
import com.astudillo.billing.job.application.JobRepository;
import com.astudillo.billing.job.application.JobTerminalFailureHook;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.shared.application.TransactionRunner;
import com.astudillo.billing.sri.application.SriGateway.ReceptionOutcome;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

/** Short fenced transactions for local artifact storage, reception permission and outcomes. */
@ApplicationScoped
public class IssuanceCoordinator implements JobTerminalFailureHook {
    public record Work(FiscalDocument document,IssuanceMetadata metadata){}
    public enum PermitKind { SEND, ALREADY_MARKED, NO_OWNER, NOT_ELIGIBLE }
    public record Permit(PermitKind kind,byte[] signedBytes){
        public Permit {signedBytes=signedBytes==null?null:signedBytes.clone();}
        @Override public byte[] signedBytes(){return signedBytes==null?null:signedBytes.clone();}
        static Permit of(PermitKind kind){return new Permit(kind,null);}
    }

    private final DocumentRepository documents;
    private final IssuanceRepository issuance;
    private final JobRepository jobs;
    private final ArtifactRepository artifacts;
    private final TransactionRunner tx;
    private final Clock clock;

    public IssuanceCoordinator(DocumentRepository documents,IssuanceRepository issuance,JobRepository jobs,
                               ArtifactRepository artifacts,TransactionRunner tx,Clock clock){
        this.documents=documents;this.issuance=issuance;this.jobs=jobs;this.artifacts=artifacts;this.tx=tx;this.clock=clock;
    }

    public Uni<Optional<Work>> load(BillingJob job){
        return documents.findDocument(job.tenantId(),job.documentId()).chain(doc->{
            if(doc.isEmpty())return Uni.createFrom().item(Optional.empty());
            return issuance.findMetadata(job.tenantId(),job.documentId())
                    .map(meta->meta.map(m->new Work(doc.get(),m)));
        });
    }

    public Uni<Optional<byte[]>> artifact(BillingJob job,ArtifactKind kind){
        return artifacts.read(job.tenantId(),job.documentId(),kind).map(found->found.map(FiscalArtifact::bytes));
    }

    public Uni<Boolean> current(BillingJob job){return jobs.isCurrentClaim(job,now());}

    /** Persist an immutable result only while this worker still owns the claim. */
    public Uni<Optional<byte[]>> storePrepared(BillingJob job,ArtifactKind kind,byte[] bytes){
        if(kind!=ArtifactKind.UNSIGNED_XML&&kind!=ArtifactKind.SIGNED_XML)
            return Uni.createFrom().failure(new IllegalArgumentException("Not an issuance preparation artifact."));
        if(bytes==null||bytes.length==0)return Uni.createFrom().failure(new IssuancePreparation.Failure(ReviewReason.INVALID_XML));
        byte[] copy=bytes.clone();
        return tx.inTransaction(()->lockCurrent(job).chain(found->{
            if(found.isEmpty()||!canPrepare(found.get()))return Uni.createFrom().item(Optional.empty());
            // Reuse any committed bytes, even if another attempt had prepared
            // them before the current worker took the lease.
            return artifact(job,kind).chain(existing->existing.isPresent()?Uni.createFrom().item(existing):
                    artifacts.storeOnce(job.tenantId(),job.documentId(),kind,copy).replaceWith(Optional.of(copy)));
        }));
    }

    /**
     * Winning send permission is a one-time durable marker. This transaction
     * locks job -> document -> issuance metadata and reads the already committed
     * exact signed bytes. No networking is performed inside the transaction.
     */
    public Uni<Permit> authorizeSend(BillingJob job){
        return tx.inTransaction(()->lockCurrent(job).chain(found->{
            if(found.isEmpty())return Uni.createFrom().item(Permit.of(PermitKind.NO_OWNER));
            Work work=found.get();
            if(work.document().state().terminal())return Uni.createFrom().item(Permit.of(PermitKind.NOT_ELIGIBLE));
            if(work.metadata().receptionMayHaveStarted())return Uni.createFrom().item(Permit.of(PermitKind.ALREADY_MARKED));
            if(!canPrepare(work))return Uni.createFrom().item(Permit.of(PermitKind.NOT_ELIGIBLE));
            return artifact(job,ArtifactKind.SIGNED_XML).chain(signed->{
                byte[] bytes=signed.orElseThrow(()->new IssuancePreparation.Failure(ReviewReason.INVALID_XML));
                if(bytes.length==0)throw new IssuancePreparation.Failure(ReviewReason.INVALID_XML);
                // The claim may have expired while waiting for a row lock.
                // Recheck it with the current clock before writing permission.
                return jobs.isCurrentClaim(job,now()).chain(current->{
                    if(!current)return Uni.createFrom().item(Permit.of(PermitKind.NO_OWNER));
                    return issuance.markReception(job.tenantId(),job.documentId(),job.claimToken(),now())
                            .map(won->won?new Permit(PermitKind.SEND,bytes):Permit.of(PermitKind.ALREADY_MARKED));
                });
            });
        }));
    }

    /**
     * A committed marker is permanent even if the process died before the
     * network call. Recovery schedules lookup, never authorizes another send.
     */
    public Uni<Boolean> recoverMarked(BillingJob job){
        return tx.inTransaction(()->lockCurrent(job).chain(found->{
            if(found.isEmpty())return Uni.createFrom().item(false);
            Work work=found.get();
            if(work.document().state().terminal()||work.document().state()==DocumentState.REVIEW_REQUIRED)
                return Uni.createFrom().item(true);
            if(!work.metadata().receptionMayHaveStarted())return Uni.createFrom().item(false);
            return handoffToLookup(work,now());
        }));
    }

    private Uni<Boolean> handoffToLookup(Work work,Instant at){
        var meta=work.metadata();
        Uni<Boolean> recorded=meta.phase()==Phase.MARKED?
                issuance.recordOutcome(meta.tenantId(),meta.documentId(),meta.receptionToken(),Phase.UNCERTAIN,
                        ReviewReason.RECOVERY_AFTER_MARKER,List.of(),at):Uni.createFrom().item(true);
        // An outstanding lookup is coalesced without changing its due time
        // or budget. Callers exclude reviewed and terminal documents.
        return recorded.chain(ok->ok?enqueueLookup(work.document(),at).replaceWith(true):Uni.createFrom().item(false));
    }

    /**
     * The original marker token identifies the only authorized send. A late
     * response may still provide useful evidence, but cannot overwrite a
     * terminal document or an already recorded definitive receipt outcome.
     */
    public Uni<Boolean> applyReception(BillingJob sender,ReceptionOutcome response){
        return tx.inTransaction(()->lockWork(sender).chain(found->{
            if(found.isEmpty())return Uni.createFrom().item(false);
            var work=found.get();var meta=work.metadata();var document=work.document();
            if(!meta.receptionMayHaveStarted()||!Objects.equals(meta.receptionToken(),sender.claimToken()))
                return Uni.createFrom().item(false);
            if(document.state().terminal()||meta.phase()==Phase.RECEIVED||meta.phase()==Phase.RETURNED)
                return Uni.createFrom().item(true);
            var decision=ReceptionDecision.classify(document.identity().accessKey(),response);
            var phase=switch(decision.kind()){
                case RECEIVED->Phase.RECEIVED;case DEFINITIVE_RETURN->Phase.RETURNED;case RECONCILE->Phase.UNCERTAIN;
            };
            return issuance.recordOutcome(sender.tenantId(),sender.documentId(),sender.claimToken(),phase,
                    decision.reason(),decision.messages(),now()).chain(recorded->{
                if(!recorded)return Uni.createFrom().item(false);
                if(document.state()==DocumentState.REVIEW_REQUIRED&&decision.kind()!=ReceptionDecision.Kind.DEFINITIVE_RETURN)
                    return Uni.createFrom().item(true); // review requires an explicit later lookup, not a renewed automatic budget
                return switch(decision.kind()){
                    case RECEIVED->transition(document,TransitionCommand.Signal.RECEIPT_CONFIRMED,decision.messages(),"sri-reception")
                            .chain(()->enqueueLookup(document)).replaceWith(true);
                    case DEFINITIVE_RETURN->transition(document,TransitionCommand.Signal.DEFINITIVE_REFUSAL,decision.messages(),"sri-reception")
                            .replaceWith(true);
                    case RECONCILE->enqueueLookup(document).replaceWith(true);
                };
            });
        }));
    }

    public Uni<Boolean> localFailure(BillingJob job,ReviewReason reason){
        return tx.inTransaction(()->lockCurrent(job).chain(found->{
            if(found.isEmpty())return Uni.createFrom().item(false);
            Work work=found.get();
            if(work.document().state().terminal())return Uni.createFrom().item(true);
            if(!canPrepare(work))return Uni.createFrom().item(false);
            return issuance.recordOutcome(job.tenantId(),job.documentId(),null,Phase.LOCAL_FAILURE,reason,List.of(),now())
                    .chain(recorded->recorded?
                            transition(work.document(),TransitionCommand.Signal.EXHAUSTED_OR_AMBIGUOUS,List.of(),"local-preparation").replaceWith(true):
                            Uni.createFrom().item(false));
        }));
    }

    @Override public JobKind kind(){return JobKind.ISSUANCE;}

    /** No terminal issuance job may strand a live document without work or review. */
    @Override public Uni<Boolean> finalizeFailure(BillingJob job,Instant at,JobStatus status,FailureCategory category,
                                                 Supplier<Uni<Boolean>> fencedUpdate){
        Instant failureAt=at.truncatedTo(ChronoUnit.MICROS);
        // The caller owns the job-finalization transaction. Keep job ->
        // document -> issuance metadata, including when the lease expired
        // but the token was not replaced. A superseded token changes nothing.
        return jobs.lockOwnedClaim(job).chain(owned->{
            if(!owned)return Uni.createFrom().item(false);
            return lockWork(job).chain(found->fencedUpdate.get().chain(won->{
                if(!won||found.isEmpty())return Uni.createFrom().item(won);
                var work=found.get();var document=work.document();
                if(document.state()!=DocumentState.PROCESSING&&document.state()!=DocumentState.RECEIVED)
                    return Uni.createFrom().item(true); // terminal or already reviewed: never reopen a lookup budget
                if(work.metadata().receptionMayHaveStarted()||document.state()==DocumentState.RECEIVED)
                    return handoffToLookup(work,failureAt).invoke(IssuanceCoordinator::requireRecorded);
                var reason=status==JobStatus.EXHAUSTED?ReviewReason.ISSUANCE_TECHNICAL_EXHAUSTED:
                        ReviewReason.ISSUANCE_TECHNICAL_FAILED;
                return issuance.recordOutcome(job.tenantId(),job.documentId(),null,Phase.LOCAL_FAILURE,reason,List.of(),failureAt)
                        .invoke(IssuanceCoordinator::requireRecorded)
                        .chain(()->transition(document,TransitionCommand.Signal.EXHAUSTED_OR_AMBIGUOUS,List.of(),
                                "issuance-job:"+status.name(),failureAt)).replaceWith(true);
            }));
        });
    }

    private static void requireRecorded(boolean recorded){
        if(!recorded)throw new IllegalStateException("Issuance terminal outcome could not be committed.");
    }

    private Uni<Optional<Work>> lockCurrent(BillingJob job){
        return jobs.lockCurrentClaim(job,now()).chain(locked->locked?lockWork(job).chain(found->
                jobs.isCurrentClaim(job,now()).map(stillCurrent->stillCurrent?found:Optional.empty())):
                Uni.createFrom().item(Optional.empty()));
    }
    private Uni<Optional<Work>> lockWork(BillingJob job){
        return documents.lockDocument(job.tenantId(),job.documentId()).chain(doc->{
            if(doc.isEmpty())return Uni.createFrom().item(Optional.empty());
            return issuance.lockMetadata(job.tenantId(),job.documentId()).map(meta->meta.map(m->new Work(doc.get(),m)));
        });
    }
    private static boolean canPrepare(Work work){
        return work.document().state()==DocumentState.PROCESSING&&work.metadata().phase()==Phase.NOT_STARTED&&
                !work.metadata().receptionMayHaveStarted();
    }
    private Uni<Void> transition(FiscalDocument document,TransitionCommand.Signal signal,List<SriMessage> messages,String source){
        return transition(document,signal,messages,source,now());
    }
    private Uni<Void> transition(FiscalDocument document,TransitionCommand.Signal signal,List<SriMessage> messages,String source,Instant at){
        String key=signal==TransitionCommand.Signal.RECEIPT_CONFIRMED||signal==TransitionCommand.Signal.DEFINITIVE_REFUSAL?
                document.identity().accessKey():null;
        var command=new TransitionCommand(signal,key,null,messages,"billing-worker",source,at);
        return documents.transition(document.identity().series().tenantId(),document.identity().id(),document.version(),
                document.state(),command).invoke(result->{
            if(result.outcome()!=DocumentRepository.Outcome.APPLIED&&result.outcome()!=DocumentRepository.Outcome.NO_OP)
                throw new IllegalStateException("Issuance document transition could not be committed.");
        }).replaceWithVoid();
    }
    private Uni<UUID> enqueueLookup(FiscalDocument document){
        return enqueueLookup(document,now());
    }
    private Uni<UUID> enqueueLookup(FiscalDocument document,Instant at){
        return jobs.enqueue(document.identity().series().tenantId(),document.identity().id(),JobKind.AUTHORIZATION_LOOKUP,
                document.identity().accessKey(),at);
    }
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
}
