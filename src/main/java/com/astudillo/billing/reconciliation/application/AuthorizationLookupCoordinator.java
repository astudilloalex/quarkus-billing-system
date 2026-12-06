package com.astudillo.billing.reconciliation.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.ArtifactKind;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.application.IssuanceRepository;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.Phase;
import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.reconciliation.domain.*;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.sri.application.SriGateway.AuthorizationOutcome;
import com.astudillo.billing.sri.application.SriGateway.AuthorizationReply;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;
import static com.astudillo.billing.reconciliation.domain.LookupProgress.Outcome.*;

/** Lookup-only recovery. Document -> lookup job -> progress is the mutation lock order. */
@ApplicationScoped
public class AuthorizationLookupCoordinator implements JobTerminalFailureHook {
    private static final Set<DocumentState> CANDIDATE_STATES=Set.of(
            DocumentState.PROCESSING,DocumentState.RECEIVED,DocumentState.REVIEW_REQUIRED);
    public sealed interface Start permits Ready,Stopped {}
    public record Ready(DocumentIdentity identity,boolean resendAvailable) implements Start {}
    public record Stopped(JobHandler.Result result) implements Start {}

    private final DocumentRepository documents;
    private final IssuanceRepository issuance;
    private final JobRepository jobs;
    private final LookupProgressRepository progress;
    private final ArtifactRepository artifacts;
    private final TransactionRunner tx;
    private final Clock clock;
    private final LookupPolicy policy;

    public AuthorizationLookupCoordinator(DocumentRepository documents,IssuanceRepository issuance,JobRepository jobs,
            LookupProgressRepository progress,ArtifactRepository artifacts,TransactionRunner tx,Clock clock,LookupPolicy policy){
        this.documents=documents;this.issuance=issuance;this.jobs=jobs;this.progress=progress;
        this.artifacts=artifacts;this.tx=tx;this.clock=clock;this.policy=policy;
    }

    public Uni<FiscalDocument> request(CallerContext caller,UUID documentId){
        if(!caller.permits(CallerContext.Permission.COMMAND))return Uni.createFrom().failure(
                new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","The required operation is not permitted."));
        return tx.inTransaction(()->documents.lockDocument(caller.tenantId(),documentId).chain(found->{
            var document=found.orElseThrow(()->new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found."));
            return eligible(document).chain(ok->{
                if(!ok)return Uni.createFrom().failure(new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"RECONCILE_NOT_ELIGIBLE",
                        "Only received or uncertain submitted documents can be reconciled."));
                Instant at=now();
                return jobs.enqueue(caller.tenantId(),documentId,JobKind.AUTHORIZATION_LOOKUP,document.identity().accessKey(),at)
                        .chain(id->jobs.findJob(caller.tenantId(),id)).chain(job->
                                progress.ensure(job.orElseThrow(),caller.subject(),at)).replaceWith(document);
            });
        }));
    }

    /** Commit budget/eligibility checks before the network operation. */
    public Uni<Start> begin(BillingJob job){
        return tx.inTransaction(()->documents.lockDocumentInStates(job.tenantId(),job.documentId(),CANDIDATE_STATES).chain(found->{
            if(found.isEmpty()||found.get().state().terminal())return stopped(new JobHandler.Completed());
            var document=found.get();
            return jobs.lockCurrentClaim(job,now()).chain(owned->{
                if(!owned)return stopped(new JobHandler.LostOwnership());
                return eligible(document).chain(ok->{
                    if(!ok)return stopped(new JobHandler.Completed());
                    return loadProgress(job).chain(cycle->{
                        Instant at=now();
                        var limit=policy.beforeCall(cycle,at);
                        if(limit.isPresent())return review(document,job,cycle,limit.get(),List.of(),at)
                                .replaceWith((Start)new Stopped(new JobHandler.Completed()));
                        return Uni.createFrom().item(new Ready(document.identity(),cycle.resendAvailable()));
                    });
                });
            });
        }));
    }

    public Uni<Boolean> current(BillingJob job){return jobs.isCurrentClaim(job,now());}

    /** Apply only results of a still-owned token; expiry alone does not discard a slow valid response. */
    public Uni<JobHandler.Result> apply(BillingJob job,AuthorizationOutcome response){
        return tx.inTransaction(()->documents.lockDocumentInStates(job.tenantId(),job.documentId(),CANDIDATE_STATES).chain(found->{
            if(found.isEmpty()||found.get().state().terminal())return completed();
            var document=found.get();
            return jobs.lockOwnedClaim(job).chain(owned->{
                if(!owned)return Uni.createFrom().item(new JobHandler.LostOwnership());
                return eligible(document).chain(ok->ok?loadProgress(job).chain(cycle->
                        applyDecision(document,job,cycle,response,now())):completed());
            });
        }));
    }

    private Uni<JobHandler.Result> applyDecision(FiscalDocument document,BillingJob job,LookupProgress cycle,
            AuthorizationOutcome response,Instant at){
        var identity=document.identity();
        var decision=AuthorizationDecision.classify(identity.accessKey(),identity.series().environment(),response);
        // Preserve explicit processing/registration or ambiguous fiscal evidence across later empty lookups.
        var remember = response instanceof AuthorizationReply reply
                && (!reply.records().isEmpty() || decision instanceof AuthorizationDecision.Review)
                ? progress.blockResend(job) : Uni.createFrom().voidItem();
        return remember.chain(() -> switch(decision){
            case AuthorizationDecision.Final finalDecision -> finalDecision.authorized()?
                    authorize(document,job,cycle,finalDecision,at):reject(document,job,cycle,finalDecision,at);
            case AuthorizationDecision.Review ambiguous ->
                    review(document,job,cycle,ambiguous.reason(),ambiguous.messages(),at).replaceWith(new JobHandler.Completed());
            case AuthorizationDecision.Pending pending -> {
                var limit=policy.afterCall(cycle,at);
                if(limit.isPresent())yield review(document,job,cycle,limit.get(),pending.messages(),at).replaceWith(new JobHandler.Completed());
                yield progress.record(job,PENDING,at).replaceWith(new JobHandler.Deferred(policy.nextDue(cycle,at)));
            }
            case AuthorizationDecision.Technical technical -> {
                var limit=policy.afterCall(cycle,at);
                // A classified technical failure consumes the ordinary job
                // retry budget as well as the polling budget. Terminal hook
                // records review in the same transaction as failed/exhausted.
                yield progress.record(job,limit.orElse(technical.reason()),at).replaceWith(
                        new JobHandler.Failed(technical.category(),technical.retryable()&&limit.isEmpty()));
            }
        });
    }

    private Uni<JobHandler.Result> authorize(FiscalDocument document,BillingJob job,LookupProgress cycle,
            AuthorizationDecision.Final decision,Instant at){
        var record=decision.record();
        byte[] wrapper=record.authorizationElement();
        return artifacts.read(job.tenantId(),job.documentId(),ArtifactKind.AUTHORIZED_XML).chain(existing->{
            if(existing.isPresent()&&!Arrays.equals(existing.get().bytes(),wrapper))
                return review(document,job,cycle,ARTIFACT_CONFLICT,record.messages(),at).replaceWith(new JobHandler.Completed());
            var evidence=new AuthorizationEvidence(record.number(),record.authorizedAt());
            // Artifact, document state, transition history, and classified outcome
            // share the caller's commit. A failed transition rolls back the artifact.
            return artifacts.storeOnce(job.tenantId(),job.documentId(),ArtifactKind.AUTHORIZED_XML,wrapper)
                    .chain(()->transition(document,cycle,TransitionCommand.Signal.AUTHORIZATION_CONFIRMED,
                            evidence,record.messages(),"sri-authorization",at))
                    .chain(()->progress.record(job,AUTHORIZED,at))
                    .chain(()->jobs.enqueue(job.tenantId(),job.documentId(),JobKind.RIDE_RENDER,job.documentId().toString(),at))
                    .replaceWith(new JobHandler.Completed());
        });
    }
    private Uni<JobHandler.Result> reject(FiscalDocument document,BillingJob job,LookupProgress cycle,
            AuthorizationDecision.Final decision,Instant at){
        return transition(document,cycle,TransitionCommand.Signal.DEFINITIVE_REFUSAL,null,decision.record().messages(),
                "sri-authorization",at).chain(()->progress.record(job,REJECTED,at)).replaceWith(new JobHandler.Completed());
    }

    private Uni<Void> review(FiscalDocument document,BillingJob job,LookupProgress cycle,LookupProgress.Outcome reason,
            List<SriMessage> messages,Instant at){
        return transition(document,cycle,TransitionCommand.Signal.EXHAUSTED_OR_AMBIGUOUS,null,messages,
                "sri-authorization:"+reason.name(),at).chain(()->progress.record(job,reason,at));
    }

    private Uni<Void> transition(FiscalDocument document,LookupProgress cycle,TransitionCommand.Signal signal,
            AuthorizationEvidence evidence,List<SriMessage> messages,String source,Instant at){
        String key=signal==TransitionCommand.Signal.EXHAUSTED_OR_AMBIGUOUS?null:document.identity().accessKey();
        var command=new TransitionCommand(signal,key,evidence,messages,cycle.requestedBy(),source,at);
        return documents.transition(document.identity().series().tenantId(),document.identity().id(),document.version(),
                document.state(),command).invoke(result->{
                    if(result.outcome()!=DocumentRepository.Outcome.APPLIED&&result.outcome()!=DocumentRepository.Outcome.NO_OP)
                        throw new IllegalStateException("Authorization transition could not be committed.");
                }).replaceWithVoid();
    }

    private Uni<Boolean> eligible(FiscalDocument document){
        if(document.state()==DocumentState.RECEIVED)return Uni.createFrom().item(true);
        if(document.state()!=DocumentState.PROCESSING&&document.state()!=DocumentState.REVIEW_REQUIRED)
            return Uni.createFrom().item(false);
        // A local preparation failure without the durable marker must never be
        // interpreted as an uncertain SRI submission.
        return issuance.findMetadata(document.identity().series().tenantId(),document.identity().id())
                .map(meta->meta.filter(m->m.receptionMayHaveStarted()&&m.phase()!=Phase.RETURNED).isPresent());
    }

    private Uni<LookupProgress> loadProgress(BillingJob job){
        return progress.find(job.tenantId(),job.documentId(),job.id()).map(found->found.filter(
                cycle->cycle.attemptCount()==job.attemptCount()).orElseThrow(()->new IllegalStateException("Missing lookup claim progress.")));
    }

    @Override public JobKind kind(){return JobKind.AUTHORIZATION_LOOKUP;}

    /** When the generic job failure budget ends, persist review atomically with the fenced status update. */
    @Override public Uni<Boolean> finalizeFailure(BillingJob job,Instant at,JobStatus status,FailureCategory category,
            Supplier<Uni<Boolean>> fencedUpdate){
        // The state predicate locks only nonterminal reconciliation candidates,
        // not QUEUED issuances. No unlocked entity is loaded before this lock.
        return documents.lockDocumentInStates(job.tenantId(),job.documentId(),CANDIDATE_STATES).chain(found->{
            if(found.isEmpty())return fencedUpdate.get();
            var document=found.get();
            return eligible(document).chain(ok->fencedUpdate.get().chain(won->{
                if(!won||!ok)return Uni.createFrom().item(won);
                return loadProgress(job).chain(cycle->{
                    var reason=switch(cycle.lastOutcome()){
                        case ATTEMPT_LIMIT,ELAPSED_LIMIT,LOCAL_FAILURE -> cycle.lastOutcome();
                        default -> TECHNICAL_EXHAUSTED;
                    };
                    return review(document,job,cycle,reason,List.of(),at).replaceWith(true);
                });
            }));
        });
    }

    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private static Uni<Start> stopped(JobHandler.Result result){return Uni.createFrom().item(new Stopped(result));}
    private static Uni<JobHandler.Result> completed(){return Uni.createFrom().item(new JobHandler.Completed());}
}
