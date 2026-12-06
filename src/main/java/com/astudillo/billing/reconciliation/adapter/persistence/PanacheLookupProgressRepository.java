package com.astudillo.billing.reconciliation.adapter.persistence;

import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.reconciliation.application.LookupProgressRepository;
import com.astudillo.billing.reconciliation.domain.LookupProgress;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.*;

@ApplicationScoped
public class PanacheLookupProgressRepository implements LookupProgressRepository,PanacheRepositoryBase<LookupProgressEntity,UUID> {
    private final ObjectMapper mapper;
    public PanacheLookupProgressRepository(ObjectMapper mapper) { this.mapper = mapper; }

    private static final String UPSERT="""
        INSERT INTO billing.authorization_lookup_progress AS existing
            (job_id,tenant_id,document_id,started_at,requested_by,last_attempt_at,attempt_count,last_outcome,updated_at)
        VALUES (:id,:tenant,:document,:started,:actor,:attemptAt,:attempts,'QUEUED',:now)
        ON CONFLICT (job_id)
        """;

    @Override public Uni<Void> ensure(BillingJob job,String actor,Instant now) {
        return upsert(job,actor,now,false);
    }

    @Override public Uni<Void> claimed(BillingJob job,Instant now) {
        return upsert(job,"billing-worker",now,true);
    }

    private Uni<Void> upsert(BillingJob job,String actor,Instant now,boolean claimed){
        if(job.kind()!=JobKind.AUTHORIZATION_LOOKUP) return Uni.createFrom().failure(new IllegalArgumentException("Not a lookup job."));
        String action=claimed?"""
            DO UPDATE SET last_attempt_at=EXCLUDED.last_attempt_at,attempt_count=EXCLUDED.attempt_count,updated_at=EXCLUDED.updated_at
            WHERE existing.tenant_id=EXCLUDED.tenant_id AND existing.document_id=EXCLUDED.document_id
                AND existing.attempt_count<EXCLUDED.attempt_count
            """:" DO NOTHING";
        // For an automatic cycle, the first due time is the original enqueue time.
        // Manual cycles create the progress row before the first claim, even when queued work coalesces.
        int attempts=job.attemptCount();
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for lookup progress."));
            return session.createNativeQuery(UPSERT+action)
                    .setParameter("id",job.id()).setParameter("tenant",job.tenantId()).setParameter("document",job.documentId())
                    .setParameter("started",job.dueAt()).setParameter("actor",actor)
                    .setParameter("attemptAt",attempts==0?null:now).setParameter("attempts",attempts).setParameter("now",now)
                    .executeUpdate().replaceWithVoid();
        });
    }

    @Override public Uni<Optional<LookupProgress>> find(UUID tenant,UUID document,UUID job){
        return Panache.withSession(()->find("tenantId=?1 and documentId=?2 and jobId=?3",tenant,document,job)
                .firstResult().map(row->Optional.ofNullable(row).map(LookupProgressEntity::toDomain)));
    }

    @Override public Uni<Optional<LookupProgress>> latest(UUID tenant,UUID document){
        return Panache.withSession(()->find("tenantId=?1 and documentId=?2 order by startedAt desc,jobId desc",tenant,document)
                .firstResult().map(row->Optional.ofNullable(row).map(LookupProgressEntity::toDomain)));
    }

    @Override public Uni<Optional<LookupProgress>> latestReview(UUID tenant,UUID document){
        var outcomes=EnumSet.of(LookupProgress.Outcome.IDENTITY_MISMATCH,LookupProgress.Outcome.INCOMPLETE_FINAL,
                LookupProgress.Outcome.CONFLICTING_FINALS,LookupProgress.Outcome.UNRECOGNIZED,LookupProgress.Outcome.ARTIFACT_CONFLICT,
                LookupProgress.Outcome.ATTEMPT_LIMIT,LookupProgress.Outcome.ELAPSED_LIMIT,LookupProgress.Outcome.LOCAL_FAILURE,
                LookupProgress.Outcome.TECHNICAL_EXHAUSTED);
        return Panache.withSession(()->find("tenantId=?1 and documentId=?2 and lastOutcome in ?3 order by updatedAt desc,jobId desc",tenant,document,outcomes)
                .firstResult().map(row->Optional.ofNullable(row).map(LookupProgressEntity::toDomain)));
    }

    @Override public Uni<Boolean> hasResendCommand(UUID tenant, UUID document, String digest) {
        return count("tenantId=?1 and documentId=?2 and resendKey=?3", tenant, document, digest).map(n -> n > 0);
    }

    @Override public Uni<Boolean> hasResendBlock(UUID tenant, UUID document) {
        return count("tenantId=?1 and documentId=?2 and blocksResend=true", tenant, document).map(n -> n > 0);
    }

    @Override public Uni<Void> blockResend(BillingJob job) {
        return update("blocksResend=true where jobId=?1 and tenantId=?2 and documentId=?3 and blocksResend=false",
                job.id(), job.tenantId(), job.documentId()).replaceWithVoid();
    }

    @Override public Uni<Boolean> createResendCycle(BillingJob job, String actor, String digest, Instant at) {
        if (job.attemptCount() != 0 || job.status() != JobStatus.QUEUED) return Uni.createFrom().item(false);
        return Panache.getSession().chain(session -> session.createNativeQuery("""
                INSERT INTO billing.authorization_lookup_progress
                    (job_id,tenant_id,document_id,started_at,requested_by,attempt_count,last_outcome,updated_at,resend_key_sha256)
                VALUES (:job,:tenant,:doc,:at,:actor,0,'QUEUED',:at,:digest)
                ON CONFLICT DO NOTHING
                """).setParameter("job", job.id()).setParameter("tenant", job.tenantId())
                .setParameter("doc", job.documentId()).setParameter("at", at).setParameter("actor", actor)
                .setParameter("digest", digest).executeUpdate().map(rows -> rows == 1));
    }

    @Override public Uni<Boolean> takeResendPermit(BillingJob job, Instant at) {
        return update("""
                resendToken=?1, resendStartedAt=?2, resendAttempt=?6 where jobId=?3 and tenantId=?4 and documentId=?5
                and attemptCount=?6 and resendKey is not null and resendToken is null and blocksResend=false
                """, job.claimToken(), at, job.id(), job.tenantId(), job.documentId(), job.attemptCount())
                .map(rows -> rows == 1);
    }

    @Override public Uni<Boolean> finishResend(BillingJob job, String result, List<SriMessage> messages, boolean blocksResend) {
        String diagnostics;
        try { diagnostics = mapper.writeValueAsString(messages); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot store reception diagnostics.", e); }
        // A slow sender can still contribute evidence after lease recovery. Never clear a prior block.
        return Panache.getSession().chain(session -> session.createNativeQuery("""
                UPDATE billing.authorization_lookup_progress
                   SET resend_result=:result, resend_messages=:messages, blocks_resend=(blocks_resend OR :block)
                 WHERE job_id=:job AND tenant_id=:tenant AND document_id=:doc
                   AND resend_token=:token AND resend_result IS NULL
                """).setParameter("result", result).setParameter("messages", diagnostics)
                .setParameter("block", blocksResend).setParameter("job", job.id()).setParameter("tenant", job.tenantId())
                .setParameter("doc", job.documentId()).setParameter("token", job.claimToken())
                .executeUpdate().map(rows -> rows == 1));
    }

    @Override public Uni<Void> record(BillingJob job,LookupProgress.Outcome outcome,Instant now){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for lookup progress."));
            return update("lastOutcome=?1, updatedAt=?2 where tenantId=?3 and documentId=?4 and jobId=?5 and attemptCount=?6",
                    outcome,now,job.tenantId(),job.documentId(),job.id(),job.attemptCount()).invoke(rows->{
                        if(rows!=1)throw new IllegalStateException("Lookup progress did not match the claimed attempt.");
                    }).replaceWithVoid();
        });
    }
}
