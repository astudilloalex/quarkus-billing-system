package com.astudillo.billing.issuance.application;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.domain.IssuanceMetadata;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.Phase;
import com.astudillo.billing.job.application.JobRepository;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Explicitly start another local issuance cycle only when reception never may have started. */
@ApplicationScoped
public class IssuanceRetryService {
    private final DocumentRepository documents;
    private final IssuanceRepository issuance;
    private final JobRepository jobs;
    private final TransactionRunner tx;
    private final Clock clock;

    public IssuanceRetryService(DocumentRepository documents,IssuanceRepository issuance,JobRepository jobs,
                                TransactionRunner tx,Clock clock){
        this.documents=documents;this.issuance=issuance;this.jobs=jobs;this.tx=tx;this.clock=clock;
    }

    public Uni<FiscalDocument> request(CallerContext caller,UUID id){
        if(!caller.permits(CallerContext.Permission.COMMAND))return Uni.createFrom().failure(new UseCaseFailure(
                UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","The required operation is not permitted."));
        UUID tenant=caller.tenantId();
        // The document serializes retry commands. Unlike a claim, we do not
        // lock or change ANY existing issuance job while holding it: the
        // status query is non-locking. If an open job exists, return or refuse;
        // terminal jobs never become active again; only this command may
        // create a replacement issuance for an existing document.
        // Inserting a new job only when no open job exists cannot invert the
        // issuance job -> document lock order of a worker or cancellation.
        return tx.inTransaction(()->documents.lockDocument(tenant,id).chain(found->{
            var document=found.orElseThrow(()->new UseCaseFailure(
                    UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found."));
            if(document.state()!=DocumentState.REVIEW_REQUIRED&&document.state()!=DocumentState.PROCESSING&&
                    document.state()!=DocumentState.QUEUED)return Uni.createFrom().failure(conflict());
            return issuance.lockMetadata(tenant,id).chain(metadata->{
                var meta=metadata.orElse(null);
                if(meta==null||meta.receptionMayHaveStarted()||
                        (meta.phase()!=Phase.NOT_STARTED&&meta.phase()!=Phase.LOCAL_FAILURE))
                    return Uni.createFrom().failure(conflict());
                return jobs.issuanceStatuses(tenant,id).chain(statuses->retry(caller,document,meta,statuses));
            });
        }));
    }

    private Uni<FiscalDocument> retry(CallerContext caller,FiscalDocument document,IssuanceMetadata meta,Set<JobStatus> statuses){
        boolean failed=statuses.contains(JobStatus.EXHAUSTED)||statuses.contains(JobStatus.FAILED);
        boolean completed=statuses.contains(JobStatus.COMPLETED);
        boolean outstanding=statuses.contains(JobStatus.QUEUED)||statuses.contains(JobStatus.CLAIMED);
        if(outstanding){
            // Concurrent requests for a cycle already restarted coalesce.
            // Do not reset its budget, accelerate it, or interrupt a CLAIMED
            // job (even one with an expired, recoverable lease).
            if((failed||completed)&&meta.phase()==Phase.NOT_STARTED&&
                    (document.state()==DocumentState.QUEUED||document.state()==DocumentState.PROCESSING))
                return Uni.createFrom().item(document);
            return Uni.createFrom().failure(conflict());
        }
        // REVIEW_REQUIRED also covers classified local preparation failures,
        // whose job completed successfully *as a workflow* without sending.
        // PROCESSING with a terminal failed job is the narrow legacy orphan case.
        boolean eligible=(document.state()==DocumentState.REVIEW_REQUIRED&&
                (failed||(completed&&meta.phase()==Phase.LOCAL_FAILURE)))||
                (document.state()==DocumentState.PROCESSING&&failed);
        if(!eligible)return Uni.createFrom().failure(conflict());

        UUID tenant=caller.tenantId(),id=document.identity().id();
        Instant at=clock.instant().truncatedTo(ChronoUnit.MICROS);
        String source="manual-issuance-retry"+(meta.reviewReason()==null?"":":"+meta.reviewReason().name());
        var command=new TransitionCommand(TransitionCommand.Signal.RETRY_ISSUANCE,null,null,List.of(),caller.subject(),source,at);
        return issuance.prepareRetry(tenant,id,at).chain(reset->{
            if(!reset)return Uni.createFrom().failure(conflict());
            // Fresh job and retry budget; the previous job and all fiscal
            // identity, idempotency key, certificate and artifacts are retained.
            return jobs.enqueue(tenant,id,JobKind.ISSUANCE,id.toString(),at)
                    .chain(()->documents.transition(tenant,id,document.version(),document.state(),command))
                    .map(result->{
                        if(result.outcome()!=DocumentRepository.Outcome.APPLIED)
                            throw new IllegalStateException("Issuance retry transition could not be committed.");
                        return result.document();
                    });
        });
    }

    private static UseCaseFailure conflict(){
        return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"ISSUANCE_RETRY_NOT_ELIGIBLE",
                "Only a previously failed issuance without a possible reception or outstanding work can be retried; reconcile uncertain submissions instead.");
    }
}
