package com.astudillo.billing.email.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.DocumentState;
import com.astudillo.billing.email.domain.*;
import com.astudillo.billing.email.domain.EmailDelivery.Status;
import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.shared.application.TransactionRunner;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;
import static com.astudillo.billing.artifact.domain.ArtifactKind.*;

/** One durable marker before SMTP, token-fenced result. Unknown handoff is
 * review-only, not an automatic duplicate send. Fiscal state never changes. */
@ApplicationScoped
public class EmailWorker implements JobHandler,JobTerminalFailureHook {
    private final EmailDeliveryRepository emails;
    private final DocumentRepository documents;
    private final ArtifactRepository artifacts;
    private final JobRepository jobs;
    private final EmailTransport transport;
    private final TransactionRunner tx;
    private final Clock clock;
    private final boolean enabled;
    public EmailWorker(EmailDeliveryRepository emails,DocumentRepository documents,ArtifactRepository artifacts,JobRepository jobs,
            EmailTransport transport,TransactionRunner tx,Clock clock,@ConfigProperty(name="billing.email.enabled") boolean enabled){
        this.emails=emails;this.documents=documents;this.artifacts=artifacts;this.jobs=jobs;this.transport=transport;
        this.tx=tx;this.clock=clock;this.enabled=enabled;
    }
    @Override public JobKind kind(){return JobKind.EMAIL_DELIVERY;}
    private sealed interface Start permits Ready,Stopped{}
    private record Ready(EmailDelivery delivery)implements Start{}
    private record Stopped(Result result)implements Start{}

    @Override public Uni<Result> handle(BillingJob job){
        return check(job).chain(start->{
            if(start instanceof Stopped stop)return Uni.createFrom().item(stop.result());
            var delivery=((Ready)start).delivery();
            if(!enabled)return localFailure(job);
            return documents.findDocument(job.tenantId(),job.documentId()).chain(found->{
                if(found.isEmpty()||found.get().state()!=DocumentState.AUTHORIZED)return localFailure(job);
                var doc=found.get();var address=RecordedRecipient.resolve(doc);
                if(address.isEmpty())return localFailure(job);
                return artifacts.read(job.tenantId(),job.documentId(),AUTHORIZED_XML).chain(xml->
                        artifacts.read(job.tenantId(),job.documentId(),RIDE_PDF).chain(pdf->{
                            if(xml.isEmpty()||pdf.isEmpty())return localFailure(job);
                            var payload=new EmailTransport.Payload(address.get(),delivery.messageId(),doc.identity().accessKey(),
                                    xml.get().bytes(),pdf.get().bytes());
                            return authorizeSend(job).chain(marked->{
                                if(!marked)return Uni.createFrom().item(new LostOwnership());
                                return jobs.isCurrentClaim(job,clock.instant()).chain(current->{
                                    if(!current)return Uni.createFrom().item(new LostOwnership());
                                    return Uni.createFrom().deferred(()->transport.send(payload))
                                            .onFailure().recoverWithItem(EmailTransport.Outcome.AMBIGUOUS)
                                            .chain(outcome->apply(job,outcome));
                                });
                            });
                        }));
            });
        });
    }
    private Uni<Start> check(BillingJob job){
        return tx.inTransaction(()->jobs.lockCurrentClaim(job,now()).chain(owned->{
            if(!owned)return stopped(new LostOwnership());
            return emails.lockForJob(job.tenantId(),job.id()).chain(found->{
                if(found.isEmpty()||!belongs(found.get(),job))return stopped(new Failed(FailureCategory.LOCAL_PREPARATION,false));
                var email=found.get();
                if(email.status()!=Status.QUEUED)return stopped(new Completed());
                if(email.sendToken()!=null){
                    if(email.sendToken().equals(job.claimToken()))return stopped(new LostOwnership());
                    // The previous claim marked a handoff, but no definitive
                    // result survived. Do not re-send under a new token.
                    return emails.update(email.terminal(Status.REVIEW_REQUIRED,now())).replaceWith((Start)new Stopped(new Completed()));
                }
                return Uni.createFrom().item(new Ready(email));
            });
        }));
    }
    /** Durable before invoking SMTP. Exposed within the application for lease recovery tests. */
    public Uni<Boolean> authorizeSend(BillingJob job){
        return tx.inTransaction(()->jobs.lockCurrentClaim(job,now()).chain(owned->{
            if(!owned)return Uni.createFrom().item(false);
            return emails.lockForJob(job.tenantId(),job.id()).chain(found->{
                if(found.isEmpty()||!belongs(found.get(),job)||found.get().status()!=Status.QUEUED||found.get().sendToken()!=null)
                    return Uni.createFrom().item(false);
                return emails.update(found.get().start(job.claimToken(),now())).replaceWith(true);
            });
        }));
    }
    private Uni<Result> apply(BillingJob job,EmailTransport.Outcome outcome){
        return tx.inTransaction(()->jobs.lockOwnedClaim(job).chain(owned->{
            if(!owned)return Uni.createFrom().item(new LostOwnership());
            return emails.lockForJob(job.tenantId(),job.id()).chain(found->{
                if(found.isEmpty()||!belongs(found.get(),job)||found.get().status()!=Status.QUEUED||
                        !job.claimToken().equals(found.get().sendToken()))return Uni.createFrom().item(new LostOwnership());
                var email=found.get();var at=now();
                return switch(outcome){
                    case ACCEPTED -> emails.update(email.terminal(Status.SENT,at)).replaceWith((Result)new Completed());
                    case AMBIGUOUS -> emails.update(email.terminal(Status.REVIEW_REQUIRED,at)).replaceWith((Result)new Completed());
                    case PERMANENT -> emails.update(email.terminal(Status.FAILED,at)).replaceWith((Result)new Failed(FailureCategory.PROTOCOL,false));
                    case TRANSIENT_PRE_HANDOFF -> emails.update(email.safelyRetry(at)).replaceWith((Result)new Failed(FailureCategory.TRANSPORT,true));
                };
            });
        }));
    }
    private Uni<Result> localFailure(BillingJob job){
        return tx.inTransaction(()->jobs.lockOwnedClaim(job).chain(owned->{
            if(!owned)return Uni.createFrom().item(new LostOwnership());
            return emails.lockForJob(job.tenantId(),job.id()).chain(found->{
                if(found.isEmpty()||!belongs(found.get(),job)||found.get().status()!=Status.QUEUED||found.get().sendToken()!=null)
                    return Uni.createFrom().item(new LostOwnership());
                return emails.update(found.get().terminal(Status.FAILED,now())).replaceWith((Result)new Failed(FailureCategory.LOCAL_PREPARATION,false));
            });
        }));
    }
    @Override public Uni<Boolean> finalizeFailure(BillingJob job,Instant at,JobStatus status,FailureCategory category,Supplier<Uni<Boolean>> fencedUpdate){
        // Match job -> delivery lock order. If the update wins, a terminal
        // queue outcome must not leave a publicly QUEUED email indefinitely.
        return fencedUpdate.get().chain(won->{
            if(!won)return Uni.createFrom().item(false);
            return emails.lockForJob(job.tenantId(),job.id()).chain(found->{
                if(found.isEmpty()||!belongs(found.get(),job)||found.get().status()!=Status.QUEUED)return Uni.createFrom().item(true);
                var email=found.get();
                return emails.update(email.terminal(email.sendToken()==null?Status.FAILED:Status.REVIEW_REQUIRED,at)).replaceWith(true);
            });
        });
    }
    private static boolean belongs(EmailDelivery delivery,BillingJob job){
        return delivery.documentId().equals(job.documentId())&&delivery.id().toString().equals(job.businessKey());
    }
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private static Uni<Start> stopped(Result result){return Uni.createFrom().item(new Stopped(result));}
}
