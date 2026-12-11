package com.astudillo.billing.job.adapter.persistence;

import com.astudillo.billing.job.application.JobRepository;
import com.astudillo.billing.job.application.JobClaimHook;
import com.astudillo.billing.job.application.JobTerminalFailureHook;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.adapter.observability.CorrelationContext;
import io.quarkus.hibernate.reactive.panache.*;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.persistence.LockModeType;
import java.time.*;
import java.util.*;

@ApplicationScoped
public class PanacheJobRepository implements JobRepository,PanacheRepositoryBase<JobEntity,UUID> {
    private final Instance<JobClaimHook> hooks;
    private final Instance<JobTerminalFailureHook> terminalHooks;
    public PanacheJobRepository(Instance<JobClaimHook> hooks,Instance<JobTerminalFailureHook> terminalHooks){
        this.hooks=hooks;this.terminalHooks=terminalHooks;
    }

    private static final String ENQUEUE="""
        WITH inserted AS (
            INSERT INTO billing.billing_jobs AS existing
                (id,tenant_id,document_id,kind,business_key,status,due_at,correlation_id)
            SELECT :id,:tenant,:document,:kind,:key,'QUEUED',:due,:correlation
            FROM billing.fiscal_documents WHERE tenant_id=:tenant AND id=:document
            ON CONFLICT (tenant_id,kind,business_key) WHERE status IN ('QUEUED','CLAIMED')
            DO UPDATE SET due_at=existing.due_at WHERE existing.document_id=EXCLUDED.document_id
            RETURNING id
        ) SELECT id FROM inserted
        """;
    private static final String CLAIM="""
        WITH candidates AS (
            SELECT id FROM billing.billing_jobs
            WHERE ((kind='ISSUANCE' AND :issuance) OR (kind='AUTHORIZATION_LOOKUP' AND :lookup) OR (kind='RIDE_RENDER' AND :ride) OR (kind='WEBHOOK_DELIVERY' AND :webhook) OR (kind='EMAIL_DELIVERY' AND :email))
            AND ((status='QUEUED' AND due_at<=:now) OR (status='CLAIMED' AND lease_until<=:now))
            ORDER BY due_at,id LIMIT :batch FOR UPDATE SKIP LOCKED
        ), claimed AS (
            UPDATE billing.billing_jobs j SET status='CLAIMED',attempt_count=j.attempt_count+1,
                claim_token=gen_random_uuid(),lease_until=:until
            FROM candidates c WHERE j.id=c.id RETURNING j.id
        ) SELECT id FROM claimed
        """;
    private static final String OWNED="tenantId = :tenant and id = :id and status = :claimed and claimToken = :token";
    private static final String CURRENT=OWNED+" and leaseUntil > :now";

    @Override public Uni<UUID> enqueue(UUID tenant,UUID document,JobKind kind,String key,Instant due) {
        if(key==null || key.isBlank() || key.length()>150) return Uni.createFrom().failure(new IllegalArgumentException("Invalid job business key."));
        return Panache.getSession().chain(session -> {
            if(session.currentTransaction()==null) return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for enqueue."));
            return session.createNativeQuery(ENQUEUE,UUID.class).setParameter("id",UUID.randomUUID())
                .setParameter("tenant",tenant).setParameter("document",document)
                .setParameter("kind",kind.name()).setParameter("key",key).setParameter("due",due).setParameter("correlation",CorrelationContext.current())
                .getSingleResultOrNull().map(id -> {
                    if(id==null) throw new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"JOB_REFERENCE_CONFLICT",
                        "The scoped job reference is not available.");
                    return id;
                });
        });
    }

    @Override public Uni<List<BillingJob>> claimDue(Set<JobKind> kinds,Instant now,Duration lease,int batch) {
        if(batch<1 || batch>1000 || lease.isNegative() || lease.isZero())
            return Uni.createFrom().failure(new IllegalArgumentException("Invalid job claim settings."));
        if(kinds.isEmpty()) return Uni.createFrom().item(List.of());
        return Panache.withTransaction(() -> Panache.getSession().chain(session ->
            session.createNativeQuery(CLAIM,UUID.class)
                .setParameter("issuance",kinds.contains(JobKind.ISSUANCE))
                .setParameter("lookup",kinds.contains(JobKind.AUTHORIZATION_LOOKUP))
                .setParameter("ride",kinds.contains(JobKind.RIDE_RENDER))
                .setParameter("webhook",kinds.contains(JobKind.WEBHOOK_DELIVERY))
                .setParameter("email",kinds.contains(JobKind.EMAIL_DELIVERY))
                .setParameter("batch",batch).setParameter("now",now).setParameter("until",now.plus(lease))
                .getResultList().chain(ids -> ids.isEmpty()?Uni.createFrom().item(List.<BillingJob>of()):
                    find("id in ?1 order by dueAt,id",ids).list().map(rows -> rows.stream().map(JobEntity::toDomain).toList()))
                .chain(claimed->applyClaimHooks(claimed,now))));
    }

    private Uni<List<BillingJob>> applyClaimHooks(List<BillingJob> claimed,Instant now) {
        Uni<Void> state=Uni.createFrom().voidItem();
        var registered=hooks.stream().toList();
        for(var job:claimed) {
            for(var hook:registered) if(hook.kind()==job.kind()) {
                state=state.chain(()->CorrelationContext.duringJob(job.correlationId(),job.id(),()->hook.onClaim(job,now)));
            }
        }
        return state.replaceWith(claimed);
    }

    @Override public Uni<Optional<BillingJob>> findJob(UUID tenant,UUID id) {
        return Panache.withSession(() -> find("tenantId = ?1 and id = ?2",tenant,id).firstResult()
            .map(row -> Optional.ofNullable(row).map(JobEntity::toDomain)));
    }

    @Override public Uni<Set<JobStatus>> issuanceStatuses(UUID tenant,UUID document){
        return Panache.withSession(()->Panache.getSession().chain(session->session.createQuery("""
                select distinct status from JobEntity
                where tenantId=:tenant and documentId=:document and kind=:kind
                """,JobStatus.class).setParameter("tenant",tenant).setParameter("document",document)
                .setParameter("kind",JobKind.ISSUANCE)
                .getResultList().map(Set::copyOf)));
    }

    @Override public Uni<Optional<BillingJob>> lockIssuanceJob(UUID tenant,UUID document){
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for cancellation."));
            // Exactly one historical issuance is required for local
            // cancellation. A manually requeued document already had a claim.
            return find("tenantId=?1 and documentId=?2 and kind=?3 and businessKey=?4 order by id",
                    tenant,document,JobKind.ISSUANCE,document.toString()).withLock(LockModeType.PESSIMISTIC_WRITE).list()
                    .map(rows->rows.size()==1?Optional.of(rows.getFirst().toDomain()):Optional.empty());
        });
    }

    @Override public Uni<Boolean> cancelUnclaimed(BillingJob job){
        if(job.kind()!=JobKind.ISSUANCE)return Uni.createFrom().item(false);
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for cancellation."));
            return update("""
                    status=?1 where tenantId=?2 and id=?3 and documentId=?4 and kind=?5
                      and status=?6 and attemptCount=0 and claimToken is null and leaseUntil is null
                    """,JobStatus.CANCELLED,job.tenantId(),job.id(),job.documentId(),JobKind.ISSUANCE,JobStatus.QUEUED)
                    .map(rows->rows==1);
        });
    }

    @Override public Uni<Boolean> isCurrentClaim(BillingJob job,Instant now) {
        var parameters=ownershipParameters(job);
        parameters.put("now",now);
        return Panache.withSession(() -> count(CURRENT,parameters).map(n -> n==1));
    }

    @Override public Uni<Boolean> lockCurrentClaim(BillingJob job,Instant now) {
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for claim lock."));
            var parameters=ownershipParameters(job);parameters.put("now",now);
            return find(CURRENT,parameters).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult().map(Objects::nonNull);
        });
    }

    @Override public Uni<Boolean> lockOwnedClaim(BillingJob job) {
        return Panache.getSession().chain(session->{
            if(session.currentTransaction()==null)return Uni.createFrom().failure(new IllegalStateException("Caller transaction required for claim lock."));
            return find(OWNED,ownershipParameters(job)).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult().map(Objects::nonNull);
        });
    }

    @Override public Uni<Boolean> complete(BillingJob claim,Instant now) {
        return change(claim,now,JobStatus.COMPLETED,claim.dueAt(),claim.failureCount(),claim.lastFailure());
    }

    @Override public Uni<Boolean> defer(BillingJob claim,Instant now,Instant nextDue) {
        if(nextDue.isBefore(now)) return Uni.createFrom().failure(new IllegalArgumentException("Deferred due time precedes current time."));
        return change(claim,now,JobStatus.QUEUED,nextDue,claim.failureCount(),claim.lastFailure());
    }

    @Override public Uni<Boolean> fail(BillingJob claim,Instant now,FailureCategory category,boolean retryable,RetryPolicy retry) {
        int failures=claim.failureCount()+1;
        JobStatus status=!retryable?JobStatus.FAILED:failures>=retry.maxFailures()?JobStatus.EXHAUSTED:JobStatus.QUEUED;
        Instant due=status==JobStatus.QUEUED?now.plus(retry.backoff(failures)):claim.dueAt();
        return change(claim,now,status,due,failures,Objects.requireNonNull(category));
    }

    private Uni<Boolean> change(BillingJob job,Instant now,JobStatus status,Instant due,int failures,FailureCategory category) {
        if(job.claimToken()==null) return Uni.createFrom().item(false);
        // Expiry permits another worker to reclaim; it does not discard a finished
        // result if the token is still the owner. Reclaim and finalization are
        // competing row updates. Once reclaim replaces the token, this update
        // affects zero rows even if that worker has already finalized the job.
        var params=ownershipParameters(job);
        params.put("status",status);params.put("due",due);params.put("failures",failures);params.put("category",category);
        return Panache.withTransaction(() -> {
            java.util.function.Supplier<Uni<Boolean>> fencedUpdate=()->update("""
                status = :status, dueAt = :due, failureCount = :failures, lastFailure = :category,
                claimToken = null, leaseUntil = null where
                """+OWNED,params).map(rows->rows==1);
            if(status==JobStatus.FAILED||status==JobStatus.EXHAUSTED){
                var registered=terminalHooks.stream().filter(hook->hook.kind()==job.kind()).toList();
                if(registered.size()>1)throw new IllegalStateException("Duplicate terminal failure hook.");
                if(!registered.isEmpty())return registered.getFirst().finalizeFailure(job,now,status,category,fencedUpdate);
            }
            return fencedUpdate.get();
        });
    }

    private static Map<String,Object> ownershipParameters(BillingJob job) {
        var parameters=new HashMap<String,Object>();
        parameters.put("tenant",job.tenantId());parameters.put("id",job.id());parameters.put("claimed",JobStatus.CLAIMED);
        parameters.put("token",job.claimToken());
        return parameters;
    }
}
