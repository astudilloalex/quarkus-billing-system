package com.astudillo.billing.reconciliation.adapter.persistence;

import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.reconciliation.application.LookupProgressRepository;
import com.astudillo.billing.reconciliation.domain.LookupProgress;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.*;

@ApplicationScoped
public class PanacheLookupProgressRepository implements LookupProgressRepository,PanacheRepositoryBase<LookupProgressEntity,UUID> {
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
