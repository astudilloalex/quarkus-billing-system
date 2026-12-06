package com.astudillo.billing.document.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.*;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.application.IssuanceRepository;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.ReviewReason;
import com.astudillo.billing.reconciliation.application.LookupProgressRepository;
import com.astudillo.billing.reconciliation.domain.LookupProgress;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.*;

/** Local read-only service: deliberately has no scheduler, signing, rendering or SRI dependency. */
@ApplicationScoped
public class DocumentReadService {
    public record Page(List<DocumentSummary> items,DocumentSearch.Cursor next){
        public Page{items=List.copyOf(items);}
    }
    public record Detail(DocumentSummary summary,FiscalSnapshot snapshot,List<String> availableArtifacts,
                         String schemaVersion,List<SriMessage> sriMessages,String reviewReason,LocalCancellation cancellation){
        public Detail{availableArtifacts=List.copyOf(availableArtifacts);sriMessages=List.copyOf(sriMessages);}
    }

    private final DocumentRepository documents;
    private final ArtifactRepository artifacts;
    private final IssuanceRepository issuance;
    private final LookupProgressRepository progress;
    public DocumentReadService(DocumentRepository documents,ArtifactRepository artifacts,IssuanceRepository issuance,
                               LookupProgressRepository progress){
        this.documents=documents;this.artifacts=artifacts;this.issuance=issuance;this.progress=progress;
    }

    public Uni<Page> search(CallerContext caller,DocumentSearch filters){
        requireRead(caller);
        return documents.search(caller.tenantId(),filters,filters.limit()+1).map(rows->{
            var items=rows.subList(0,Math.min(rows.size(),filters.limit()));
            DocumentSearch.Cursor next=rows.size()>filters.limit()?new DocumentSearch.Cursor(items.getLast().createdAt(),items.getLast().id()):null;
            return new Page(items,next);
        });
    }

    public Uni<Detail> detail(CallerContext caller,UUID id){
        requireRead(caller);UUID tenant=caller.tenantId();
        return documents.findDocument(tenant,id).chain(found->{
            var doc=found.orElseThrow(DocumentReadService::notFound);
            return artifacts.listMetadata(tenant,id).chain(list->review(tenant,doc).chain(reason->cancellation(tenant,doc).map(cancelled->
                    new Detail(DocumentSummary.from(doc),doc.snapshot(),list.stream().map(a->a.kind().wireName()).sorted().toList(),
                            doc.identity().schemaVersion(),doc.sriMessages(),reason,cancelled))));
        });
    }

    public Uni<FiscalArtifact> artifact(CallerContext caller,UUID id,ArtifactKind kind){
        requireRead(caller);
        return artifacts.read(caller.tenantId(),id,kind).map(found->found.orElseThrow(DocumentReadService::notFound));
    }

    private Uni<LocalCancellation> cancellation(UUID tenant,FiscalDocument doc){
        if(doc.state()!=DocumentState.CANCELLED)return Uni.createFrom().nullItem();
        return documents.history(tenant,doc.identity().id()).map(events->events.stream()
                .filter(event->event.current()==DocumentState.CANCELLED).findFirst().map(LocalCancellation::from)
                .orElseThrow(()->new IllegalStateException("Cancelled document has no local history.")));
    }

    private Uni<String> review(UUID tenant,FiscalDocument doc){
        if(doc.state().terminal())return Uni.createFrom().nullItem();
        UUID id=doc.identity().id();
        return (doc.state()==DocumentState.REVIEW_REQUIRED?progress.latestReview(tenant,id):Uni.createFrom().item(Optional.<LookupProgress>empty()))
                .chain(lookup->{
                    if(lookup.isPresent())return Uni.createFrom().item(lookupReason(lookup.get().lastOutcome()));
                    return issuance.findMetadata(tenant,id).map(meta->meta.map(m->m.reviewReason()).map(DocumentReadService::issuanceReason)
                            .orElse(doc.state()==DocumentState.REVIEW_REQUIRED?"The document requires local review.":null));
                });
    }
    private static String lookupReason(LookupProgress.Outcome outcome){
        return switch(outcome){
            case IDENTITY_MISMATCH -> "Authorization evidence does not match the fiscal identity.";
            case INCOMPLETE_FINAL -> "Authorization evidence is missing required material.";
            case CONFLICTING_FINALS -> "SRI returned conflicting final decisions.";
            case UNRECOGNIZED -> "The authorization status is unrecognized.";
            case ARTIFACT_CONFLICT -> "Authorization evidence conflicts with an immutable stored artifact.";
            case ATTEMPT_LIMIT -> "Authorization lookup attempts exhausted.";
            case ELAPSED_LIMIT -> "Authorization lookup elapsed-time limit reached.";
            case LOCAL_FAILURE -> "The local authorization contract or configuration is unavailable.";
            case TECHNICAL_EXHAUSTED -> "Authorization lookup technical retry budget exhausted.";
            default -> "Authorization requires review.";
        };
    }
    private static String issuanceReason(ReviewReason reason){
        return switch(reason){
            case PREPARATION_UNAVAILABLE -> "Verified local fiscal preparation is unavailable.";
            case INVALID_XML -> "Local fiscal XML did not pass preparation or validation.";
            case SIGNER_UNAVAILABLE -> "The selected signing credential is unavailable.";
            case LOCAL_PREPARATION_FAILED -> "Local fiscal preparation could not complete.";
            case ISSUANCE_TECHNICAL_EXHAUSTED -> "Technical issuance retry budget exhausted before reception.";
            case ISSUANCE_TECHNICAL_FAILED -> "Technical issuance failed before reception.";
            case RECOVERY_AFTER_MARKER -> "A previous worker may have started reception.";
            case RECEPTION_UNCERTAIN -> "The reception outcome is uncertain.";
            case RECEPTION_KEY_RECONCILIATION -> "The existing access key requires authorization reconciliation.";
            case RECEPTION_UNRECOGNIZED -> "Reception evidence is incomplete or unrecognized.";
        };
    }
    private static void requireRead(CallerContext caller){
        if(!caller.permits(CallerContext.Permission.READ))throw new UseCaseFailure(
                UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","The required operation is not permitted.");
    }
    private static UseCaseFailure notFound(){return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found.");}
}
