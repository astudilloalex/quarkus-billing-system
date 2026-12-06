package com.astudillo.billing.reconciliation.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.ArtifactKind;
import com.astudillo.billing.artifact.domain.FiscalArtifact;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.application.IssuanceRepository;
import com.astudillo.billing.issuance.domain.*;
import com.astudillo.billing.job.application.JobRepository;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.sri.application.SriGateway.*;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.*;
import java.util.*;

/** An explicit operator command grants one conditional send to a fresh authorization lookup cycle. */
@ApplicationScoped
public class ReceptionResubmission {
    private final DocumentRepository documents;
    private final IssuanceRepository issuance;
    private final LookupProgressRepository progress;
    private final JobRepository jobs;
    private final ArtifactRepository artifacts;
    private final TransactionRunner tx;
    private final Clock clock;

    public ReceptionResubmission(DocumentRepository documents, IssuanceRepository issuance, LookupProgressRepository progress,
                                 JobRepository jobs, ArtifactRepository artifacts, TransactionRunner tx, Clock clock) {
        this.documents = documents;
        this.issuance = issuance;
        this.progress = progress;
        this.jobs = jobs;
        this.artifacts = artifacts;
        this.tx = tx;
        this.clock = clock;
    }

    public Uni<FiscalDocument> request(CallerContext caller, UUID id, String commandKey) {
        if (!caller.permits(CallerContext.Permission.COMMAND))
            throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN, "FORBIDDEN", "Billing command permission required.");
        String digest = CommandFingerprint.keyDigest(commandKey);
        UUID tenant = caller.tenantId();
        return tx.inTransaction(() -> documents.lockDocument(tenant, id).chain(found -> {
            var document = found.orElseThrow(() -> new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND, "NOT_FOUND",
                    "The resource was not found."));
            return progress.hasResendCommand(tenant, id, digest).chain(replay -> {
                if (replay) return Uni.createFrom().item(document);
                return eligible(document).chain(ok -> {
                    if (!ok) throw conflict();
                    var now = clock.instant();
                    return jobs.enqueue(tenant, id, JobKind.AUTHORIZATION_LOOKUP, document.identity().accessKey(), now)
                            .chain(jobId -> jobs.findJob(tenant, jobId))
                            .chain(job -> progress.createResendCycle(job.orElseThrow(), caller.subject(), digest, now))
                            .invoke(created -> { if (!created) throw conflict(); })
                            .replaceWith(document);
                });
            });
        }));
    }

    private Uni<Boolean> eligible(FiscalDocument document) {
        if (document.state() != DocumentState.REVIEW_REQUIRED) return Uni.createFrom().item(false);
        var identity = document.identity();
        UUID tenant = identity.series().tenantId(), id = identity.id();
        return issuance.findMetadata(tenant, id).chain(found -> {
            if (found.isEmpty()) return Uni.createFrom().item(false);
            var meta = found.get();
            if (!meta.receptionMayHaveStarted() || meta.phase() != IssuanceMetadata.Phase.UNCERTAIN
                    || (meta.reviewReason() != IssuanceMetadata.ReviewReason.RECOVERY_AFTER_MARKER
                        && meta.reviewReason() != IssuanceMetadata.ReviewReason.RECEPTION_UNCERTAIN)
                    || !meta.receptionMessages().isEmpty()) return Uni.createFrom().item(false);
            return jobs.issuanceStatuses(tenant, id).chain(states -> {
                if (states.contains(JobStatus.QUEUED) || states.contains(JobStatus.CLAIMED))
                    return Uni.createFrom().item(false);
                return progress.hasResendBlock(tenant, id).map(blocked -> !blocked);
            });
        });
    }

    public Uni<Optional<byte[]>> permit(BillingJob job, DocumentIdentity identity, AuthorizationOutcome response) {
        String key = identity.accessKey();
        if (!(response instanceof AuthorizationReply reply) || !key.equals(reply.requestedKey())
                || !key.equals(reply.queriedKey()) || reply.reportedCount() != 0 || !reply.records().isEmpty())
            return Uni.createFrom().item(Optional.empty());
        return tx.inTransaction(() -> documents.lockDocument(job.tenantId(), job.documentId()).chain(found -> {
            if (found.isEmpty()) return Uni.createFrom().item(Optional.empty());
            return jobs.lockCurrentClaim(job, clock.instant()).chain(owned -> {
                if (!owned) return Uni.createFrom().item(Optional.empty());
                return eligible(found.get()).chain(ok -> ok ? reserveBytes(job) : Uni.createFrom().item(Optional.empty()));
            });
        }));
    }

    private Uni<Optional<byte[]>> reserveBytes(BillingJob job) {
        return artifacts.read(job.tenantId(), job.documentId(), ArtifactKind.SIGNED_XML).chain(artifact -> {
            var bytes = artifact.map(FiscalArtifact::bytes).filter(xml -> xml.length > 0);
            if (bytes.isEmpty()) throw new IllegalStateException("The stored signed XML is missing.");
            return progress.takeResendPermit(job, clock.instant()).map(won -> won ? bytes : Optional.empty());
        });
    }

    public Uni<Void> record(BillingJob job, DocumentIdentity identity, ReceptionOutcome response) {
        var decision = ReceptionDecision.classify(identity.accessKey(), response);
        var result = decision.reason() == null ? decision.kind().name() : decision.reason().name();
        return tx.inTransaction(() -> documents.lockDocument(job.tenantId(), job.documentId()).chain(found -> {
            var document = found.orElseThrow();
            return progress.finishResend(job, result, decision.messages(), response instanceof ReceptionReply).chain(recorded -> {
                if (!recorded || document.state().terminal() || decision.kind() != ReceptionDecision.Kind.RECEIVED)
                    return Uni.createFrom().voidItem();
                var receipt = new TransitionCommand(TransitionCommand.Signal.RECEIPT_CONFIRMED, identity.accessKey(),
                        null, decision.messages(), "billing-worker", "sri-reception-resubmission", clock.instant());
                return documents.transition(job.tenantId(), job.documentId(), document.version(), document.state(), receipt)
                        .invoke(applied -> {
                            if (applied.outcome() != DocumentRepository.Outcome.APPLIED && applied.outcome() != DocumentRepository.Outcome.NO_OP)
                                throw new IllegalStateException("Could not record resubmission receipt.");
                        }).replaceWithVoid();
            });
        }));
    }

    private static UseCaseFailure conflict() {
        return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT, "RESUBMISSION_NOT_ELIGIBLE",
                "Resubmission requires a reviewed uncertain reception without SRI registration evidence or active work.");
    }
}
