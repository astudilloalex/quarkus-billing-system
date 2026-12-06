package com.astudillo.billing.issuance.application;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.job.application.JobClaimHook;
import com.astudillo.billing.job.domain.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;

@ApplicationScoped
public class IssuanceClaimHook implements JobClaimHook {
    private final DocumentRepository documents;
    private final IssuanceRepository issuance;
    public IssuanceClaimHook(DocumentRepository documents,IssuanceRepository issuance){this.documents=documents;this.issuance=issuance;}
    @Override public JobKind kind(){return JobKind.ISSUANCE;}
    @Override public Uni<Void> onClaim(BillingJob job,Instant now){
        // The queue already owns the job row. Lock the document next,
        // which establishes the order used by local cancellation.
        return issuance.findMetadata(job.tenantId(),job.documentId()).chain(metadata->{
            if(metadata.isEmpty())return Uni.createFrom().voidItem(); // old non-issuance fixtures
            return documents.lockDocument(job.tenantId(),job.documentId()).chain(found->{
                var document=found.orElseThrow(()->new IllegalStateException("Issuance document missing."));
                if(document.state()!=DocumentState.QUEUED)return Uni.createFrom().voidItem();
                var command=new TransitionCommand(TransitionCommand.Signal.CLAIM,null,null,List.of(),
                        "billing-worker","issuance-job-claim",now);
                return documents.transition(job.tenantId(),job.documentId(),document.version(),document.state(),command)
                        .invoke(result->{
                            if(result.outcome()!=DocumentRepository.Outcome.APPLIED)
                                throw new IllegalStateException("Issuance claim could not move the document atomically.");
                        }).replaceWithVoid();
            });
        });
    }
}
