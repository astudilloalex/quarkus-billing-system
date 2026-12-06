package com.astudillo.billing.email.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.DocumentState;
import com.astudillo.billing.email.domain.*;
import com.astudillo.billing.issuance.domain.CommandFingerprint;
import com.astudillo.billing.job.application.JobRepository;
import com.astudillo.billing.job.domain.JobKind;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.astudillo.billing.artifact.domain.ArtifactKind.*;

@ApplicationScoped
public class EmailService {
    private final DocumentRepository documents;
    private final ArtifactRepository artifacts;
    private final EmailDeliveryRepository emails;
    private final JobRepository jobs;
    private final TransactionRunner tx;
    private final Clock clock;
    private final boolean enabled;
    private final String messageDomain;
    public EmailService(DocumentRepository documents,ArtifactRepository artifacts,EmailDeliveryRepository emails,JobRepository jobs,
            TransactionRunner tx,Clock clock,@ConfigProperty(name="billing.email.enabled") boolean enabled,
            @ConfigProperty(name="billing.email.message-id-domain") String messageDomain){
        if(messageDomain.length()>215||!RecordedRecipient.valid("id@"+messageDomain))throw new IllegalStateException("Invalid email message-ID domain.");
        this.documents=documents;this.artifacts=artifacts;this.emails=emails;this.jobs=jobs;this.tx=tx;this.clock=clock;
        this.enabled=enabled;this.messageDomain=messageDomain;
    }
    public Uni<EmailDelivery> accept(CallerContext caller,UUID document,String key){
        require(caller,CallerContext.Permission.COMMAND);
        String digest=CommandFingerprint.keyDigest(key);
        UUID tenant=caller.tenantId();
        // Serialize acceptance for this immutable document; the DB uniqueness
        // constraint is permanent, not just an outstanding-job uniqueness.
        return tx.inTransaction(()->documents.lockDocument(tenant,document).chain(found->{
            var doc=found.orElseThrow(EmailService::notFound);
            return emails.findByKey(tenant,document,digest).chain(existing->{
                if(existing.isPresent())return Uni.createFrom().item(existing.get());
                if(doc.state()!=DocumentState.AUTHORIZED)throw notReady();
                return artifacts.metadata(tenant,document,AUTHORIZED_XML).chain(xml->
                        artifacts.metadata(tenant,document,RIDE_PDF).chain(pdf->{
                            if(xml.isEmpty()||pdf.isEmpty())throw notReady();
                            if(RecordedRecipient.resolve(doc).isEmpty())throw new UseCaseFailure(UseCaseFailure.Kind.VALIDATION,
                                    "RECIPIENT_EMAIL_UNAVAILABLE","The document does not have one usable recorded recipient email.");
                            if(!enabled)throw new UseCaseFailure(UseCaseFailure.Kind.UNAVAILABLE,"EMAIL_DELIVERY_UNAVAILABLE","Email delivery is not configured.");
                            UUID id=UUID.randomUUID();var now=clock.instant().truncatedTo(ChronoUnit.MICROS);
                            String messageId="<"+id+"@"+messageDomain+">";
                            return jobs.enqueue(tenant,document,JobKind.EMAIL_DELIVERY,id.toString(),now)
                                    .chain(job->emails.insert(EmailDelivery.queued(id,tenant,document,job,digest,messageId,now)));
                        }));
            });
        }));
    }
    public Uni<EmailDelivery> get(CallerContext caller,UUID document,UUID delivery){
        require(caller,CallerContext.Permission.READ);
        return emails.findDelivery(caller.tenantId(),document,delivery).map(found->found.orElseThrow(EmailService::notFound));
    }
    private static UseCaseFailure notReady(){return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"ARTIFACTS_NOT_READY","The authorized XML and RIDE must both be available.");}
    private static UseCaseFailure notFound(){return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found.");}
    private static void require(CallerContext caller,CallerContext.Permission permission){
        if(!caller.permits(permission))throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","You do not have permission for this operation.");
    }
}
