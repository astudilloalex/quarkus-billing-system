package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.*;
import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import java.util.concurrent.atomic.AtomicReference;
import static com.astudillo.billing.job.domain.JobKind.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import static com.astudillo.billing.artifact.domain.ArtifactKind.*;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.numbering.application.*;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import org.junit.jupiter.api.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import static com.astudillo.billing.document.domain.DocumentState.*;
import static com.astudillo.billing.document.domain.TransitionCommand.Signal.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class DocumentRepositoryTest {
    @Inject TenantRegistry tenants;
    @Inject IssuerRepository issuers;
    @Inject LocationRepository locations;
    @Inject SequenceService sequences;
    @Inject AccessKeyGenerator keys;
    @Inject DocumentRepository documents;
    @Inject ArtifactRepository artifacts;
    @Inject JobRepository jobs;
    @Inject JobRunner runner;
    UUID tenant,other,issuerId,pointId;
    FiscalDocument accepted;

    @BeforeEach
    void setup() throws Throwable {
        tenant=UUID.randomUUID();other=UUID.randomUUID();issuerId=UUID.randomUUID();pointId=UUID.randomUUID();
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(tenant,"Doc fixture",true)));
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(other,"Other",true)));
        String ruc="01"+String.format(Locale.ROOT,"%011d",new java.security.SecureRandom().nextLong(100_000_000_000L));
        VertxContextSupport.subscribeAndAwait(() -> issuers.insert(new Issuer(issuerId,tenant,ruc,"Original name",null,"Cuenca",true,
                "123",null,false,SriEnvironment.TEST,RecordStatus.ACTIVE,now,now)));
        UUID estab=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> locations.insertEstablishment(new Establishment(estab,tenant,issuerId,
                "001","Original location",RecordStatus.ACTIVE,now,now)));
        VertxContextSupport.subscribeAndAwait(() -> locations.insertPoint(new EmissionPoint(pointId,tenant,estab,"002",null,RecordStatus.ACTIVE,now,now)));
        accepted=VertxContextSupport.subscribeAndAwait(() -> Panache.withTransaction(() ->
            locations.resolvePoint(tenant,pointId).chain(site -> sequences.allocate(tenant,issuerId,pointId,DocumentType.INVOICE,SriEnvironment.TEST)
                .chain(allocation -> {
                    var date=LocalDate.parse("2026-02-07");var k=keys.generate(date,allocation.series(),allocation.number(),"01234567");
                    var identity=new DocumentIdentity(UUID.randomUUID(),allocation.series(),date,
                        String.format(Locale.ROOT,"%09d",allocation.number()),k.accessKey(),k.numericCode(),"1.1.0");
                    var snapshot=new FiscalSnapshot(FiscalSnapshot.IssuerSnapshot.from(site.orElseThrow()),
                        Map.of("lines",List.of(Map.of("description","Café & libros","unitPrice",new BigDecimal("12.50")))));
                    return documents.insert(FiscalDocument.accepted(identity,snapshot,now),"synthetic-writer","acceptance");
                }))));
    }

    TransitionCommand command(TransitionCommand.Signal signal) {
        var evidence=switch(signal){case RECEIPT_CONFIRMED,DEFINITIVE_REFUSAL,AUTHORIZATION_CONFIRMED -> accepted.identity().accessKey();default -> null;};
        return new TransitionCommand(signal,evidence,signal==AUTHORIZATION_CONFIRMED?new AuthorizationEvidence("local-authorization",
            OffsetDateTime.parse("2026-02-07T07:05:00-05:00")):null,List.of(new SriMessage("43","Mensaje original á","RECEPTION","INFO","Detalle")),
            "fixture-worker","local-fixture",Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    DocumentRepository.TransitionResult transition(UUID scope,long version,DocumentState status,TransitionCommand.Signal signal) throws Throwable {
        return VertxContextSupport.subscribeAndAwait(() -> documents.transition(scope,accepted.identity().id(),version,status,command(signal)));
    }

    @Test
    void roundTripSnapshotAndScopedTransitions() throws Throwable {
        var id=accepted.identity().id();
        var found=VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow();
        assertEquals(accepted,found);assertEquals("000000001",found.identity().sequence());assertEquals("01234567",found.identity().numericCode());
        assertEquals(LocalDate.parse("2026-02-07"),found.identity().issueDate());
        VertxContextSupport.subscribeAndAwait(() -> issuers.update(tenant,issuerId,old ->
            new Issuer(old.id(),old.tenantId(),old.taxId(),"Changed issuer",old.tradeName(),old.headOfficeAddress(),old.accountingRequired(),
                old.specialTaxpayerNumber(),old.withholdingAgentCode(),old.rimpeTaxpayer(),old.environment(),old.status(),old.createdAt(),old.updatedAt())));
        assertEquals("Original name",VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow().snapshot().issuer().legalName());
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(other,id)).isEmpty());
        assertEquals(DocumentRepository.Outcome.NOT_FOUND,transition(other,0,QUEUED,CLAIM).outcome());
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,0,QUEUED,CLAIM).outcome());
        assertEquals(DocumentRepository.Outcome.INVALID,transition(tenant,1,PROCESSING,CANCEL_LOCAL).outcome());
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,1,PROCESSING,RECEIPT_CONFIRMED).outcome());
        assertEquals(DocumentRepository.Outcome.NO_OP,transition(tenant,1,PROCESSING,RECEIPT_CONFIRMED).outcome());
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,2,RECEIVED,AUTHORIZATION_CONFIRMED).outcome());
        assertEquals(DocumentRepository.Outcome.NO_OP,transition(tenant,2,RECEIVED,DEFINITIVE_REFUSAL).outcome());
        var doc=VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow();
        assertEquals(AUTHORIZED,doc.state());assertEquals(3,doc.version());assertEquals("Mensaje original á",doc.sriMessages().getFirst().message());
        assertEquals(OffsetDateTime.parse("2026-02-07T07:05:00-05:00"),doc.authorization().date());
        var events=VertxContextSupport.subscribeAndAwait(() -> documents.history(tenant,id));
        assertEquals(List.of(QUEUED,PROCESSING,RECEIVED,AUTHORIZED),events.stream().map(DocumentTransition::current).toList());
        assertNull(events.getFirst().previous());assertEquals("synthetic-writer",events.getFirst().actor());
        assertEquals("local-fixture",events.getLast().source());assertNotNull(events.getLast().occurredAt());
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> documents.history(other,id)).isEmpty());
    }

    @Test
    void rollbackLeavesDocumentAndHistoryUnchanged() throws Throwable {
        var id=accepted.identity().id();
        assertThrows(IllegalStateException.class, () -> VertxContextSupport.subscribeAndAwait(() ->
            Panache.withTransaction(() -> documents.transition(tenant,id,0,QUEUED,command(CLAIM)).chain(result -> {
                assertEquals(DocumentRepository.Outcome.APPLIED,result.outcome());
                return Uni.createFrom().failure(new IllegalStateException("Rollback fixture"));
            }))));
        assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow().state());
        assertEquals(1,VertxContextSupport.subscribeAndAwait(() -> documents.history(tenant,id)).size());
    }

    @Test
    void twoStaleWritersCannotBothWin() throws Throwable {
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,0,QUEUED,CLAIM).outcome());
        try(var executor=Executors.newFixedThreadPool(2)) {
            Future<DocumentRepository.Outcome> a=executor.submit(() -> attempt(RECEIPT_CONFIRMED));
            Future<DocumentRepository.Outcome> b=executor.submit(() -> attempt(DEFINITIVE_REFUSAL));
            var outcomes=List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
            assertEquals(1,outcomes.stream().filter(o -> o==DocumentRepository.Outcome.APPLIED).count());
        }
        var doc=VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,accepted.identity().id())).orElseThrow();
        assertEquals(2,doc.version());
        assertEquals(3,VertxContextSupport.subscribeAndAwait(() -> documents.history(tenant,accepted.identity().id())).size());
    }

    @Test
    void artifactRoundTripAndTenantScope() throws Throwable {
        var id=accepted.identity().id();
        byte[] xml="<?xml version=\"1.0\"?><factura>Café &amp; libros</factura>".getBytes(StandardCharsets.UTF_8);
        byte[] pdf=pdfFixture();
        for(var kind:ArtifactKind.values()) {
            byte[] input=kind==RIDE_PDF?pdf:xml;
            var metadata=VertxContextSupport.subscribeAndAwait(() -> artifacts.storeOnce(tenant,id,kind,input));
            var artifact=VertxContextSupport.subscribeAndAwait(() -> artifacts.read(tenant,id,kind)).orElseThrow();
            assertEquals(metadata,artifact.metadata());
            assertArrayEquals(input,artifact.bytes());
            artifact.bytes()[0]=0;
            assertArrayEquals(input,artifact.bytes());
            assertEquals(kind.mediaType(),metadata.mediaType());
            assertEquals(input.length,metadata.byteLength());
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input)),metadata.sha256());
            assertEquals(metadata,VertxContextSupport.subscribeAndAwait(() -> artifacts.metadata(tenant,id,kind)).orElseThrow());
            assertTrue(VertxContextSupport.subscribeAndAwait(() -> artifacts.read(other,id,kind)).isEmpty());
            assertTrue(VertxContextSupport.subscribeAndAwait(() -> artifacts.metadata(other,id,kind)).isEmpty());
        }
        assertEquals(4,VertxContextSupport.subscribeAndAwait(() -> artifacts.listMetadata(tenant,id)).size());
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> artifacts.listMetadata(other,id)).isEmpty());
        var denied=assertThrows(UseCaseFailure.class,()->VertxContextSupport.subscribeAndAwait(
            () -> artifacts.storeOnce(other,id,SIGNED_XML,xml)));
        assertEquals("DOCUMENT_NOT_FOUND",denied.code());
    }

    @Test
    void concurrentArtifactWritesCoalesceAndConflictPreservesFirst() throws Throwable {
        var id=accepted.identity().id();
        byte[] bytes="<factura>á</factura>".getBytes(StandardCharsets.UTF_8);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var a=executor.submit(()->store(id,bytes));var b=executor.submit(()->store(id,bytes));
            assertEquals(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
        }
        assertEquals(1,VertxContextSupport.subscribeAndAwait(() -> artifacts.listMetadata(tenant,id)).size());
        var conflict=assertThrows(UseCaseFailure.class,()->VertxContextSupport.subscribeAndAwait(
            () -> artifacts.storeOnce(tenant,id,SIGNED_XML,new byte[]{9})));
        assertEquals("ARTIFACT_INTEGRITY_CONFLICT",conflict.code());
        assertArrayEquals(bytes,VertxContextSupport.subscribeAndAwait(()->artifacts.read(tenant,id,SIGNED_XML)).orElseThrow().bytes());
    }

    @Test
    void artifactAndLifecycleRollbackAndEmptyArtifactAreDistinct() throws Throwable {
        var id=accepted.identity().id();
        assertTrue(VertxContextSupport.subscribeAndAwait(()->artifacts.read(tenant,id,RIDE_PDF)).isEmpty());
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(() ->
            Panache.withTransaction(() -> documents.transition(tenant,id,0,QUEUED,command(CLAIM))
                .chain(result -> artifacts.storeOnce(tenant,id,SIGNED_XML,new byte[]{1,2,3}))
                .chain(metadata -> Uni.createFrom().failure(new IllegalStateException("rollback fixture"))))));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->artifacts.read(tenant,id,SIGNED_XML)).isEmpty());
        assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,id)).orElseThrow().state());
        VertxContextSupport.subscribeAndAwait(()->artifacts.storeOnce(tenant,id,RIDE_PDF,new byte[0]));
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->artifacts.read(tenant,id,RIDE_PDF)).orElseThrow().bytes().length);
    }

    @Test
    void concurrentDueClaimsAreDisjointAndCompletedStop() throws Throwable {
        Instant now=Instant.parse("1990-01-01T00:00:00Z");
        var keys=new ArrayList<UUID>();
        for(int i=0;i<4;i++) keys.add(enqueue(ISSUANCE,"claim-"+UUID.randomUUID(),now));
        var future=enqueue(ISSUANCE,"future-"+UUID.randomUUID(),now.plusSeconds(1000));
        try(var executor=Executors.newFixedThreadPool(2)) {
            var a=executor.submit(()->claim(ISSUANCE,now,2));
            var b=executor.submit(()->claim(ISSUANCE,now,2));
            var first=a.get(20,TimeUnit.SECONDS);var second=b.get(20,TimeUnit.SECONDS);
            var union=new HashSet<UUID>();
            var all=new ArrayList<BillingJob>(first);all.addAll(second);
            for(var job:all) {
                assertTrue(union.add(job.id()),"One row must not have two active owners.");
                assertNotNull(job.claimToken());assertEquals(JobStatus.CLAIMED,job.status());
                assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.isCurrentClaim(job,now)));
                assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(job,now.plusSeconds(1))));
            }
            assertEquals(Set.copyOf(keys),union);
        }
        assertTrue(claim(ISSUANCE,now,10).isEmpty());
        assertEquals(JobStatus.QUEUED,job(future).status());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.findJob(other,future)).isEmpty());
        var futureClaim=claim(ISSUANCE,now.plusSeconds(1000),10).getFirst();
        assertEquals(future,futureClaim.id());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(futureClaim,now.plusSeconds(1001))));
    }

    @Test
    void expiredLeaseIsRecoveredAndFailureBudgetIsFinite() throws Throwable {
        Instant now=Instant.parse("1991-01-01T00:00:00Z");String key="recover-"+UUID.randomUUID();
        UUID id=enqueue(AUTHORIZATION_LOOKUP,key,now);
        var old=claim(AUTHORIZATION_LOOKUP,now,1).getFirst();
        assertEquals(id,old.id());
        var recoveryTime=now.plusSeconds(31);
        // A crashed process does not finalize. The expired token cannot start new work.
        assertFalse(VertxContextSupport.subscribeAndAwait(()->jobs.isCurrentClaim(old,recoveryTime)));
        var current=claim(AUTHORIZATION_LOOKUP,recoveryTime,1).getFirst();
        assertEquals(old.id(),current.id());assertNotEquals(old.claimToken(),current.claimToken());
        assertEquals(2,current.attemptCount());
        assertFalse(VertxContextSupport.subscribeAndAwait(()->jobs.complete(old,recoveryTime)));
        assertFalse(VertxContextSupport.subscribeAndAwait(()->jobs.defer(old,recoveryTime,recoveryTime.plusSeconds(5))));
        assertFalse(VertxContextSupport.subscribeAndAwait(()->jobs.fail(old,recoveryTime,FailureCategory.TRANSPORT,true,
            new RetryPolicy(2,Duration.ofSeconds(5),Duration.ofSeconds(30)))));
        var poll= recoveryTime.plusSeconds(20);
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.defer(current,recoveryTime,poll)));
        assertEquals(0,job(id).failureCount());
        assertTrue(claim(AUTHORIZATION_LOOKUP,poll.minusSeconds(1),1).isEmpty());
        var retry=new RetryPolicy(2,Duration.ofSeconds(5),Duration.ofSeconds(30));
        var attempt=claim(AUTHORIZATION_LOOKUP,poll,1).getFirst();
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.fail(attempt,poll,FailureCategory.TRANSPORT,true,retry)));
        assertEquals(JobStatus.QUEUED,job(id).status());assertEquals(poll.plusSeconds(5),job(id).dueAt());
        assertEquals(1,job(id).failureCount());
        assertTrue(claim(AUTHORIZATION_LOOKUP,poll.plusSeconds(4),1).isEmpty());
        var last=claim(AUTHORIZATION_LOOKUP,poll.plusSeconds(5),1).getFirst();
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.fail(last,poll.plusSeconds(5),FailureCategory.PROTOCOL,true,retry)));
        assertEquals(JobStatus.EXHAUSTED,job(id).status());assertEquals(2,job(id).failureCount());
        assertEquals(FailureCategory.PROTOCOL,job(id).lastFailure());
        assertFalse(VertxContextSupport.subscribeAndAwait(()->jobs.complete(last,poll.plusSeconds(6))));
        assertTrue(claim(AUTHORIZATION_LOOKUP,poll.plusSeconds(100),10).isEmpty());
        // New authorization lookup for the same logical key after a terminal attempt is allowed.
        UUID newId=enqueue(AUTHORIZATION_LOOKUP,key,poll.plusSeconds(100));
        assertNotEquals(id,newId);
        var terminal=claim(AUTHORIZATION_LOOKUP,poll.plusSeconds(100),1).getFirst();
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.fail(terminal,poll.plusSeconds(100),
            FailureCategory.LOCAL_PREPARATION,false,retry)));
        assertEquals(JobStatus.FAILED,job(newId).status());
    }

    @Test
    void enqueueCoalescesAndRollsBackWithDocumentTransaction() throws Throwable {
        Instant now=Instant.parse("1992-01-01T00:00:00Z");String key="once-"+UUID.randomUUID();
        AtomicReference<UUID> rolledBack=new AtomicReference<>();
        UUID doc=accepted.identity().id();
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(()->Panache.withTransaction(
            () -> jobs.enqueue(tenant,doc,ISSUANCE,key,now).chain(id -> {
                rolledBack.set(id);return Uni.createFrom().failure(new IllegalStateException("rollback fixture"));
            }))));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.findJob(tenant,rolledBack.get())).isEmpty());
        UUID id=enqueue(ISSUANCE,key,now);
        assertEquals(id,enqueue(ISSUANCE,key,now.plusSeconds(500)));
        assertEquals(now,job(id).dueAt());
        var c=claim(ISSUANCE,now,1).getFirst();assertEquals(id,c.id());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(c,now)));
    }

    @Test
    void runnerCommitsLeaseBeforeFakeHandlerAndDoesNotKeepTransactionOpen() throws Throwable {
        Instant past=Instant.parse("1993-01-01T00:00:00Z");
        UUID id=enqueue(ISSUANCE,"handler-"+UUID.randomUUID(),past);
        var observed=new AtomicReference<UUID>();
        var handlerFailure=new AtomicReference<Throwable>();
        var fake=new JobHandler() {
            @Override public JobKind kind() {return ISSUANCE;}
            @Override public Uni<Result> handle(BillingJob claim) {
                return Panache.withSession(()->Panache.getSession().chain(session -> {
                    assertNull(session.currentTransaction(),"Handler must not run in claim transaction.");
                    // Read from a separate Vert.x context/thread to prove committed visibility.
                    var context=io.vertx.core.Vertx.currentContext();
                    return Uni.createFrom().completionStage(CompletableFuture.supplyAsync(()->{
                        try {return VertxContextSupport.subscribeAndAwait(
                            () -> jobs.findJob(tenant,id)).orElseThrow();}
                        catch(Throwable t) {throw new CompletionException(t);}
                    })).emitOn(task->context.runOnContext(ignored->task.run()));
                })).map(stored -> {
                    assertEquals(id,claim.id());assertEquals(claim.claimToken(),stored.claimToken());
                    assertEquals(JobStatus.CLAIMED,stored.status());observed.set(claim.id());
                    return (Result)new Completed();
                }).onFailure().invoke(handlerFailure::set);
            }
        };
        VertxContextSupport.subscribeAndAwait(()->runner.runBatch(List.of(fake)));
        assertNull(handlerFailure.get(),()->"Fake handler failed: "+handlerFailure.get());
        assertEquals(id,observed.get());assertEquals(JobStatus.COMPLETED,job(id).status());
    }

    @Test
    void slowSuccessfulHandlerIsCompletedExactlyOnceWithoutReclaim() throws Throwable {
        var time=new ControlledClock(Instant.parse("1989-01-01T00:00:00Z"));
        var slowRunner=runnerWithClock(time);
        UUID id=enqueue(ISSUANCE,"slow-"+UUID.randomUUID(),time.instant());
        var executions=new java.util.concurrent.atomic.AtomicInteger();
        var handler=new JobHandler() {
            @Override public JobKind kind() {return ISSUANCE;}
            @Override public Uni<Result> handle(BillingJob claim) {
                executions.incrementAndGet();
                time.advance(Duration.ofSeconds(61));
                return Uni.createFrom().item(new Completed());
            }
        };
        var first=VertxContextSupport.subscribeAndAwait(()->slowRunner.runBatch(List.of(handler)));
        var second=VertxContextSupport.subscribeAndAwait(()->slowRunner.runBatch(List.of(handler)));
        var stored=job(id);
        assertEquals("COMPLETED/1/0/1",stored.status()+"/"+stored.attemptCount()+"/"+stored.failureCount()+"/"+executions.get());
        assertEquals(new JobRunner.BatchResult(1,1,0,0),first);
        assertEquals(new JobRunner.BatchResult(0,0,0,0),second);
    }

    @Test
    void competingWorkerReclaimsAndFinalizesBeforeOriginalWorkerReturns() throws Throwable {
        var time=new ControlledClock(Instant.parse("1988-01-01T00:00:00Z"));
        var original=runnerWithClock(time);
        var competitor=runnerWithClock(time);
        UUID id=enqueue(ISSUANCE,"competing-"+UUID.randomUUID(),time.instant());
        var oldToken=new AtomicReference<UUID>();
        var newToken=new AtomicReference<UUID>();
        var winnerResult=new AtomicReference<JobRunner.BatchResult>();
        var handlerFailure=new AtomicReference<Throwable>();
        var winningHandler=new JobHandler() {
            @Override public JobKind kind() {return ISSUANCE;}
            @Override public Uni<Result> handle(BillingJob claim) {
                assertEquals(id,claim.id());
                newToken.set(claim.claimToken());
                return Uni.createFrom().item(new Completed());
            }
        };
        var originalHandler=new JobHandler() {
            @Override public JobKind kind() {return ISSUANCE;}
            @Override public Uni<Result> handle(BillingJob claim) {
                assertEquals(id,claim.id());
                oldToken.set(claim.claimToken());
                time.advance(Duration.ofSeconds(61));
                var context=io.vertx.core.Vertx.currentContext();
                // The competing scheduler gets its own Vert.x context and database session.
                return Uni.createFrom().completionStage(CompletableFuture.supplyAsync(()->{
                    try {return VertxContextSupport.subscribeAndAwait(()->competitor.runBatch(List.of(winningHandler)));}
                    catch(Throwable t) {throw new CompletionException(t);}
                })).emitOn(task->context.runOnContext(ignored->task.run()))
                    .map(result -> {
                        winnerResult.set(result);
                        return (Result)new Completed();
                    }).onFailure().invoke(handlerFailure::set);
            }
        };
        var result=VertxContextSupport.subscribeAndAwait(()->original.runBatch(List.of(originalHandler)));
        assertNull(handlerFailure.get(),()->"Competing worker failed: "+handlerFailure.get());
        assertNotNull(oldToken.get());assertNotNull(newToken.get());
        assertNotEquals(oldToken.get(),newToken.get());
        assertEquals(new JobRunner.BatchResult(1,1,0,0),winnerResult.get());
        assertEquals(new JobRunner.BatchResult(1,0,0,1),result);
        var stored=job(id);
        assertEquals(JobStatus.COMPLETED,stored.status());
        assertEquals(2,stored.attemptCount());assertEquals(0,stored.failureCount());
        assertEquals(new JobRunner.BatchResult(0,0,0,0),
            VertxContextSupport.subscribeAndAwait(()->competitor.runBatch(List.of(winningHandler))));
    }

    @Test
    void lateDeferralAndFailureArePersistedOnlyForUnreplacedToken() throws Throwable {
        Instant now=Instant.parse("1987-01-01T00:00:00Z");
        UUID id=enqueue(AUTHORIZATION_LOOKUP,"late-"+UUID.randomUUID(),now);
        var deferred=claim(AUTHORIZATION_LOOKUP,now,1).getFirst();
        Instant late=now.plusSeconds(31);
        var poll=late.plusSeconds(10);
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.defer(deferred,late,poll)));
        assertEquals(JobStatus.QUEUED,job(id).status());
        assertEquals(poll,job(id).dueAt());
        assertEquals(0,job(id).failureCount());
        var failed=claim(AUTHORIZATION_LOOKUP,poll,1).getFirst();
        var failedAt=poll.plusSeconds(31);
        var retry=new RetryPolicy(1,Duration.ofSeconds(5),Duration.ofSeconds(30));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.fail(failed,failedAt,FailureCategory.TRANSPORT,true,retry)));
        assertEquals(JobStatus.EXHAUSTED,job(id).status());
        assertEquals(1,job(id).failureCount());
    }

    private JobRunner runnerWithClock(Clock clock) {
        return new JobRunner(jobs,clock,1,Duration.ofSeconds(60),5,Duration.ofSeconds(5),Duration.ofMinutes(5));
    }

    private static final class ControlledClock extends Clock {
        private final AtomicReference<Instant> time;
        private final ZoneId zone;
        ControlledClock(Instant start) {this(new AtomicReference<>(start),ZoneOffset.UTC);}
        private ControlledClock(AtomicReference<Instant> time,ZoneId zone) {this.time=time;this.zone=zone;}
        @Override public ZoneId getZone() {return zone;}
        @Override public Clock withZone(ZoneId zone) {return new ControlledClock(time,zone);}
        @Override public Instant instant() {return time.get();}
        void advance(Duration duration) {time.updateAndGet(t -> t.plus(duration));}
    }

    UUID enqueue(JobKind kind,String businessKey,Instant due) throws Throwable {
        return VertxContextSupport.subscribeAndAwait(()->Panache.withTransaction(
            ()->jobs.enqueue(tenant,accepted.identity().id(),kind,businessKey,due)));
    }

    BillingJob job(UUID id) throws Throwable {
        return VertxContextSupport.subscribeAndAwait(()->jobs.findJob(tenant,id)).orElseThrow();
    }

    List<BillingJob> claim(JobKind kind,Instant now,int batch) throws Exception {
        try {return VertxContextSupport.subscribeAndAwait(()->jobs.claimDue(Set.of(kind),now,Duration.ofSeconds(30),batch));}
        catch(Throwable t) {throw t instanceof Exception e?e:new RuntimeException(t);}
    }

    private static byte[] pdfFixture() {
        var file=new StringBuilder("%PDF-1.4\n");
        var offsets=new ArrayList<Integer>();
        for(String object:List.of("<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] >>")) {
            offsets.add(file.length());
            file.append(offsets.size()).append(" 0 obj\n").append(object).append("\nendobj\n");
        }
        int xref=file.length();
        file.append("xref\n0 4\n0000000000 65535 f \n");
        offsets.forEach(offset->file.append(String.format(Locale.ROOT,"%010d 00000 n \n",offset)));
        file.append("trailer\n<< /Root 1 0 R /Size 4 >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return file.toString().getBytes(StandardCharsets.US_ASCII);
    }

    ArtifactMetadata store(UUID id,byte[] bytes) throws Exception {
        try {return VertxContextSupport.subscribeAndAwait(()->artifacts.storeOnce(tenant,id,SIGNED_XML,bytes));}
        catch(Throwable t) {throw t instanceof Exception e?e:new RuntimeException(t);}
    }

    DocumentRepository.Outcome attempt(TransitionCommand.Signal signal) throws Exception {
        try {return transition(tenant,1,PROCESSING,signal).outcome();}
        catch(Throwable t) {throw t instanceof Exception e?e:new RuntimeException(t);}
    }
}
