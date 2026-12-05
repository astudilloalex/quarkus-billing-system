package com.astudillo.billing.ride.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.*;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.DocumentState;
import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.shared.application.TransactionRunner;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import static com.astudillo.billing.artifact.domain.ArtifactKind.*;

/** Rendering has its own job/retry budget and never alters an authorization decision. */
@ApplicationScoped
public class RideWorker implements JobHandler {
    private final DocumentRepository documents;
    private final ArtifactRepository artifacts;
    private final JobRepository jobs;
    private final RideRenderer renderer;
    private final TransactionRunner tx;
    private final Clock clock;

    public RideWorker(DocumentRepository documents,ArtifactRepository artifacts,JobRepository jobs,RideRenderer renderer,
                      TransactionRunner tx,Clock clock){
        this.documents=documents;this.artifacts=artifacts;this.jobs=jobs;this.renderer=renderer;this.tx=tx;this.clock=clock;
    }
    @Override public JobKind kind(){return JobKind.RIDE_RENDER;}
    @Override public Uni<Result> handle(BillingJob job){
        return documents.findDocument(job.tenantId(),job.documentId()).chain(found->{
            if(found.isEmpty()||found.get().state()!=DocumentState.AUTHORIZED)return completed();
            return artifacts.metadata(job.tenantId(),job.documentId(),RIDE_PDF).chain(existing->{
                if(existing.isPresent())return completed();
                return jobs.isCurrentClaim(job,clock.instant()).chain(current->{
                    if(!current)return Uni.createFrom().item(new LostOwnership());
                    // These are read-only sessions, not a transaction spanning rendering.
                    return artifacts.read(job.tenantId(),job.documentId(),AUTHORIZED_XML).chain(wrapper->{
                        if(wrapper.isEmpty())return invalid();
                        return artifacts.read(job.tenantId(),job.documentId(),SIGNED_XML).chain(signed->{
                            if(signed.isEmpty())return invalid();
                            return renderer.render(found.get(),wrapper.get().bytes(),signed.get().bytes())
                                    .chain(bytes->store(job,bytes));
                        });
                    });
                });
            });
        }).onFailure(RideRenderFailure.class).recoverWithItem(failure->new Failed(FailureCategory.LOCAL_PREPARATION,
                ((RideRenderFailure)failure).kind()!=RideRenderFailure.Kind.INVALID_EVIDENCE));
    }
    private Uni<Result> store(BillingJob job,byte[] bytes){
        if(bytes==null||bytes.length<5||bytes[0]!='%'||bytes[1]!='P'||bytes[2]!='D'||bytes[3]!='F'||bytes[4]!='-')
            return Uni.createFrom().item(new Failed(FailureCategory.LOCAL_PREPARATION,true));
        return tx.inTransaction(()->jobs.lockOwnedClaim(job).chain(owned->{
            if(!owned)return Uni.createFrom().item(new LostOwnership());
            // A competing completion may have committed the first artifact while
            // we rendered. Reuse it, rather than attempting to overwrite bytes.
            return artifacts.metadata(job.tenantId(),job.documentId(),RIDE_PDF).chain(existing->
                    existing.isPresent()?completed():artifacts.storeOnce(job.tenantId(),job.documentId(),RIDE_PDF,bytes)
                            .replaceWith((Result)new Completed()));
        }));
    }
    private static Uni<Result> completed(){return Uni.createFrom().item(new Completed());}
    private static Uni<Result> invalid(){return Uni.createFrom().item(new Failed(FailureCategory.LOCAL_PREPARATION,false));}
}
