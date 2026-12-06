package com.astudillo.billing.document.application;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.application.IssuanceRepository;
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

/** Local cancellation competes with the initial issuance claim under the same job -> document lock order. */
@ApplicationScoped
public class CancellationService {
    public record Result(UUID id,DocumentState status,Instant cancelledAt){}
    private final DocumentRepository documents;
    private final IssuanceRepository issuance;
    private final JobRepository jobs;
    private final TransactionRunner tx;
    private final Clock clock;
    public CancellationService(DocumentRepository documents,IssuanceRepository issuance,JobRepository jobs,TransactionRunner tx,Clock clock){
        this.documents=documents;this.issuance=issuance;this.jobs=jobs;this.tx=tx;this.clock=clock;
    }

    public Uni<Result> cancel(CallerContext caller,UUID id,String submittedReason){
        if(!caller.permits(CallerContext.Permission.COMMAND))return Uni.createFrom().failure(new UseCaseFailure(
                UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","The required operation is not permitted."));
        String reason=reason(submittedReason);UUID tenant=caller.tenantId();
        return tx.inTransaction(()->jobs.lockIssuanceJob(tenant,id).chain(job->
                documents.lockDocument(tenant,id).chain(found->{
                    var document=found.orElseThrow(()->new UseCaseFailure(
                            UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found."));
                    if(document.state()==DocumentState.CANCELLED)return original(tenant,id);
                    if(document.state()!=DocumentState.QUEUED||job.isEmpty()||!unclaimed(job.get()))return Uni.createFrom().failure(conflict());
                    return issuance.lockMetadata(tenant,id).chain(meta->{
                        if(meta.isEmpty()||meta.get().receptionMayHaveStarted()||meta.get().phase()!=Phase.NOT_STARTED)
                            return Uni.createFrom().failure(conflict());
                        return jobs.cancelUnclaimed(job.get()).chain(retired->{
                            if(!retired)return Uni.createFrom().failure(conflict());
                            Instant at=clock.instant().truncatedTo(ChronoUnit.MICROS);
                            var command=new TransitionCommand(TransitionCommand.Signal.CANCEL_LOCAL,null,null,List.of(),
                                    caller.subject(),"local-cancellation",at,reason);
                            return documents.transition(tenant,id,document.version(),DocumentState.QUEUED,command).map(result->{
                                if(result.outcome()!=DocumentRepository.Outcome.APPLIED)throw conflict();
                                return new Result(id,DocumentState.CANCELLED,at);
                            });
                        });
                    });
                })));
    }

    private Uni<Result> original(UUID tenant,UUID id){
        return documents.history(tenant,id).map(events->events.stream().filter(event->event.current()==DocumentState.CANCELLED)
                .findFirst().map(event->new Result(id,DocumentState.CANCELLED,event.occurredAt()))
                .orElseThrow(()->new IllegalStateException("Cancelled document has no local transition.")));
    }
    private static boolean unclaimed(BillingJob job){
        return job.status()==JobStatus.QUEUED&&job.attemptCount()==0&&job.claimToken()==null&&job.leaseUntil()==null;
    }
    private static String reason(String value){
        String trimmed=value==null?"":value.strip();
        if(trimmed.isBlank()||trimmed.codePointCount(0,trimmed.length())>250||
                trimmed.codePoints().anyMatch(c->c==0||c>=0xD800&&c<=0xDFFF))
            throw UseCaseFailure.invalid("reason","Provide a cancellation reason of 1 to 250 characters after trimming.");
        return trimmed;
    }
    private static UseCaseFailure conflict(){
        return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"DOCUMENT_NOT_CANCELLABLE",
                "Only an unclaimed queued document with no reception attempt can be cancelled locally.");
    }
}
