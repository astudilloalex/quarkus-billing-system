package com.astudillo.billing.issuance.application;

import com.astudillo.billing.certificate.application.*;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.fiscal.application.FiscalValidation;
import com.astudillo.billing.issuance.domain.*;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.job.application.JobRepository;
import com.astudillo.billing.job.domain.JobKind;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.numbering.application.AccessKeyGenerator;
import com.astudillo.billing.numbering.application.SequenceRepository;
import com.astudillo.billing.numbering.domain.FiscalSeries;
import com.astudillo.billing.shared.application.TransactionRunner;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@ApplicationScoped
public class IssuanceService {
    public record Acceptance(FiscalDocument document,boolean waited,boolean finished){}
    private record Preflight(UUID version,UseCaseFailure failure){}

    private final IssuerRepository issuers;
    private final LocationRepository locations;
    private final CertificateRepository certificates;
    private final CertificateProtector protector;
    private final SequenceRepository sequences;
    private final AccessKeyGenerator keys;
    private final DocumentRepository documents;
    private final IssuanceRepository issuance;
    private final JobRepository jobs;
    private final TransactionRunner transactions;
    private final Clock clock;
    private final Vertx vertx;

    public IssuanceService(IssuerRepository issuers,LocationRepository locations,CertificateRepository certificates,
                           CertificateProtector protector,SequenceRepository sequences,AccessKeyGenerator keys,
                           DocumentRepository documents,IssuanceRepository issuance,JobRepository jobs,
                           TransactionRunner transactions,Clock clock,Vertx vertx){
        this.issuers=issuers;this.locations=locations;this.certificates=certificates;this.protector=protector;
        this.sequences=sequences;this.keys=keys;this.documents=documents;this.issuance=issuance;this.jobs=jobs;
        this.transactions=transactions;this.clock=clock;this.vertx=vertx;
    }

    public Uni<Acceptance> accept(CallerContext caller,IssuanceCommand command,String idempotencyKey,
                                   IssuanceValidation validation,Duration wait){
        if(!caller.permits(CallerContext.Permission.COMMAND))return Uni.createFrom().failure(forbidden());
        if(wait==null||wait.isNegative()||wait.compareTo(Duration.ofSeconds(5))>0)
            return Uni.createFrom().failure(new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"INVALID_PREFERENCE","Wait cannot exceed five seconds."));
        String keyDigest=CommandFingerprint.keyDigest(idempotencyKey);
        String fingerprint=CommandFingerprint.fingerprint(command);
        UUID tenant=caller.tenantId(),issuer=command.issuerId();
        return issuers.findIssuer(tenant,issuer).chain(owned->{
            if(owned.isEmpty())return Uni.createFrom().failure(notFound());
            // Ownership is checked first, but active configuration/validation
            // must never prevent replay of a committed matching command.
            return issuance.findKey(tenant,issuer,command.documentType(),keyDigest)
                    .chain(existing->existing.isPresent()?replay(tenant,existing.get(),fingerprint):
                            preflight(tenant,issuer).chain(preflight->transactions.inTransaction(()->
                                    reserveAndAccept(caller,command,keyDigest,fingerprint,validation,preflight))));
        }).chain(document->{
            if(wait.isZero())return Uni.createFrom().item(new Acceptance(document,false,false));
            long deadline=System.nanoTime()+wait.toNanos();
            var latest=new AtomicReference<>(document);
            return awaitDecision(tenant,document,deadline,latest)
                    .ifNoItem().after(wait).recoverWithItem(latest::get)
                    .map(result->new Acceptance(result,true,finished(result)));
        });
    }

    private Uni<FiscalDocument> reserveAndAccept(CallerContext caller,IssuanceCommand command,String keyDigest,String fingerprint,
                                                  IssuanceValidation validation,Preflight preflight){
        UUID tenant=caller.tenantId(),issuer=command.issuerId(),candidate=UUID.randomUUID();
        return issuance.reserve(tenant,issuer,command.documentType(),keyDigest,fingerprint,candidate,now())
                .chain(reservation->{
                    if(!reservation.created())return replay(tenant,reservation.key(),fingerprint);
                    // Preflight ran outside the transaction. If another request
                    // won, the replay above ignores all changed configuration.
                    return locations.lockForIssuance(tenant,issuer,command.emissionPointId()).chain(found->{
                        var site=found.orElseThrow(IssuanceService::notFound);
                        if(!site.eligible())return Uni.createFrom().failure(new UseCaseFailure(
                                UseCaseFailure.Kind.CONFLICT,"INACTIVE_LOCATION","The issuing hierarchy is inactive."));
                        // Resolve the scoped point before exposing a configuration
                        // conflict, so a missing/foreign point is always 404.
                        if(preflight.failure()!=null)return Uni.createFrom().failure(preflight.failure());
                        FiscalValidation.requireIssuerRuc(site.issuer().taxId());
                        // Issuer lock serializes certificate rotation and
                        // configuration changes. Recheck the exact active
                        // preflight version before allocating the sequence.
                        return certificates.active(tenant,issuer).chain(active->{
                            var meta=active.map(ProtectedCertificate::metadata).orElseThrow(IssuanceService::unavailable);
                            if(!meta.id().equals(preflight.version())||!meta.active()||!validAt(meta.validFrom(),meta.validUntil(),now()))
                                return Uni.createFrom().failure(unavailable());
                            return validation.validate(command,site).chain(fiscalData->{
                                var snapshot=new FiscalSnapshot(FiscalSnapshot.IssuerSnapshot.from(site),fiscalData);
                                var series=FiscalSeries.from(site,command.documentType(),site.issuer().environment());
                                return sequences.allocate(series).chain(number->{
                                    var key=keys.generate(command.issueDate(),series,number);
                                    var identity=new DocumentIdentity(candidate,series,command.issueDate(),
                                            String.format(Locale.ROOT,"%09d",number),key.accessKey(),key.numericCode(),command.schemaVersion());
                                    Instant acceptedAt=now();
                                    var document=FiscalDocument.accepted(identity,snapshot,acceptedAt);
                                    return documents.insert(document,caller.subject(),"issuance-acceptance")
                                            .chain(saved->issuance.insertMetadata(IssuanceMetadata.accepted(tenant,candidate,issuer,
                                                    command.documentType(),meta.id(),acceptedAt)).replaceWith(saved))
                                            .chain(saved->jobs.enqueue(tenant,candidate,JobKind.ISSUANCE,candidate.toString(),acceptedAt)
                                                    .replaceWith(saved));
                                });
                            });
                        });
                    });
                });
    }

    private Uni<Preflight> preflight(UUID tenant,UUID issuer){
        // Decrypt and check the active signing credential before opening the
        // acceptance transaction. No private material leaves this method.
        return certificates.active(tenant,issuer).chain(found->{
            var stored=found.orElseThrow(IssuanceService::unavailable);
            var metadata=stored.metadata();
            if(!metadata.active()||!validAt(metadata.validFrom(),metadata.validUntil(),now()))
                return Uni.createFrom().failure(unavailable());
            return protector.unlock(stored).map(identity->{
                if(!metadata.id().equals(identity.certificateId())||
                        !(identity.privateKey() instanceof RSAPrivateKey privateKey)||
                        !(identity.certificate().getPublicKey() instanceof RSAPublicKey publicKey)||
                        publicKey.getModulus().bitLength()<2048||!publicKey.getModulus().equals(privateKey.getModulus()))
                    throw unavailable();
                return new Preflight(metadata.id(),null);
            });
        }).onFailure(UseCaseFailure.class).recoverWithItem(failure->new Preflight(null,unavailable()));
    }

    private Uni<FiscalDocument> replay(UUID tenant,IssuanceRepository.KeyRecord key,String fingerprint){
        if(!key.fingerprint().equals(fingerprint))return Uni.createFrom().failure(new UseCaseFailure(
                UseCaseFailure.Kind.CONFLICT,"IDEMPOTENCY_CONFLICT","The Idempotency-Key was already used for different business data."));
        return documents.findDocument(tenant,key.documentId()).map(found->found.orElseThrow(
                ()->new IllegalStateException("Committed issuance key has no document.")));
    }

    /** Read-only waiting after the acceptance transaction commits. */
    private Uni<FiscalDocument> awaitDecision(UUID tenant,FiscalDocument current,long deadline,AtomicReference<FiscalDocument> latest){
        latest.set(current);
        long remaining=deadline-System.nanoTime();
        if(finished(current)||remaining<=0)return Uni.createFrom().item(current);
        long delay=Math.max(1,Math.min(100,TimeUnit.NANOSECONDS.toMillis(remaining)));
        return Uni.createFrom().<Void>emitter(out->{
            long timer=vertx.setTimer(delay,id->out.complete(null));
            out.onTermination(()->vertx.cancelTimer(timer));
        }).chain(()->documents.findDocument(tenant,current.identity().id()))
                .chain(found->awaitDecision(tenant,found.orElseThrow(IssuanceService::notFound),deadline,latest));
    }

    public static boolean finished(FiscalDocument document){
        return document.state().terminal()||document.state()==DocumentState.REVIEW_REQUIRED;
    }
    private Instant now(){return clock.instant().truncatedTo(ChronoUnit.MICROS);}
    private static boolean validAt(Instant from,Instant until,Instant instant){
        return !instant.isBefore(from)&&!instant.isAfter(until);
    }
    private static UseCaseFailure unavailable(){return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,
            "SIGNER_UNAVAILABLE","The issuer has no usable selected signing credential.");}
    private static UseCaseFailure notFound(){return new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found.");}
    private static UseCaseFailure forbidden(){return new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","You do not have permission for this operation.");}
}
