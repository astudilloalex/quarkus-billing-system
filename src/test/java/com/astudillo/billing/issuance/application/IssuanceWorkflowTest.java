package com.astudillo.billing.issuance.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.*;
import com.astudillo.billing.certificate.application.*;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.application.DocumentSearch;
import com.astudillo.billing.document.application.CancellationService;
import com.astudillo.billing.email.application.*;
import com.astudillo.billing.email.domain.EmailDelivery;
import com.astudillo.billing.email.adapter.smtp.QuarkusEmailTransport;
import io.quarkus.mailer.MockMailbox;
import io.vertx.ext.mail.mailencoder.MailEncoder;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.adapter.http.FixtureIssuanceResource;
import com.astudillo.billing.issuance.adapter.preparation.XmlSigningPreparation;
import com.astudillo.billing.issuance.domain.*;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.*;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.invoice.adapter.xml.InvoiceWireMapper;
import com.astudillo.billing.purchasesettlement.adapter.xml.PurchaseSettlementWireMapper;
import com.astudillo.billing.creditnote.adapter.xml.CreditNoteWireMapper;
import com.astudillo.billing.debitnote.adapter.xml.DebitNoteWireMapper;
import com.astudillo.billing.withholding.adapter.xml.WithholdingWireMapper;
import com.astudillo.billing.dispatchguide.adapter.xml.DispatchGuideWireMapper;
import com.astudillo.billing.signature.application.FiscalSigner;
import com.astudillo.billing.xml.application.FiscalXml;
import com.astudillo.billing.xml.adapter.VerifiedWireFixture;
import com.astudillo.billing.xml.adapter.FiscalXmlAdapter;
import com.astudillo.billing.xml.adapter.FiscalWireMapper;
import jakarta.enterprise.inject.Instance;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.test.junit.QuarkusMock;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.numbering.application.*;
import com.astudillo.billing.numbering.domain.FiscalSeries;
import com.astudillo.billing.reconciliation.application.*;
import com.astudillo.billing.reconciliation.domain.*;
import com.astudillo.billing.ride.application.*;
import com.astudillo.billing.operations.application.OperationsTelemetry;
import com.astudillo.billing.operations.adapter.QueueSampler;
import io.micrometer.core.instrument.MeterRegistry;
import org.eclipse.microprofile.config.ConfigProvider;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import com.astudillo.billing.reconciliation.domain.LookupProgress.Outcome;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.sri.adapter.soap.SriSoapGateway;
import com.astudillo.billing.sri.application.SriGateway;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.*;
import com.astudillo.billing.tenant.domain.Tenant;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;
import jakarta.inject.Inject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.SecureRandom;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static com.astudillo.billing.artifact.domain.ArtifactKind.*;
import static com.astudillo.billing.document.domain.DocumentState.*;
import static com.astudillo.billing.job.domain.JobKind.*;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.endsWith;

@QuarkusTest
class IssuanceWorkflowTest {
    @TempDir static Path directory;
    static Path archive;
    static final String PASSWORD="disposable-issuance-certificate";
    static final Duration LEASE=Duration.ofSeconds(60);
    @Inject TenantRegistry tenants;
    @Inject IssuerRepository issuers;
    @Inject LocationRepository locations;
    @Inject CertificateRepository certificates;
    @Inject CertificateProtector protector;
    @Inject SequenceRepository sequences;
    @Inject AccessKeyGenerator keys;
    @Inject DocumentRepository documents;
    @Inject CancellationService cancellation;
    @Inject IssuanceRepository issuance;
    @Inject JobRepository jobs;
    @Inject ArtifactRepository artifacts;
    @Inject LookupProgressRepository lookupProgress;
    @Inject TransactionRunner tx;
    @Inject IssuanceService service;
    @Inject Vertx vertx;
    @Inject ObjectMapper json;
    @Inject InvoiceWireMapper invoiceMapper;
    @Inject PurchaseSettlementWireMapper purchaseMapper;
    @Inject CreditNoteWireMapper creditMapper;
    @Inject DebitNoteWireMapper debitMapper;
    @Inject WithholdingWireMapper withholdingMapper;
    @Inject DispatchGuideWireMapper guideMapper;
    @Inject Instance<FiscalWireMapper> wireMappers;
    @Inject FiscalSigner fiscalSigner;
    @Inject IssuancePreparation realPreparation;
    @Inject RideRenderer rideRenderer;
    @Inject OperationsTelemetry telemetry;
    @Inject CorrelationProvider correlations;
    @Inject MeterRegistry metrics;
    @Inject QueueSampler queueSampler;
    @Inject EmailDeliveryRepository emails;
    @Inject EmailTransport emailTransport;
    @Inject MockMailbox mailbox;

    UUID tenant,other,issuer,point,certificate;
    String taxId;
    CallerContext caller;
    MutableClock clock;
    IssuanceCoordinator coordinator;
    FakePreparation preparation;
    LoopbackSri sri;
    IssuanceWorker worker;
    JobRunner runner;
    final AtomicReference<SriGateway.AuthorizationOutcome> lastLookupResponse=new AtomicReference<>();
    final AtomicReference<BillingJob> lastLookupClaim=new AtomicReference<>();
    static final OffsetDateTime AUTHORIZATION_TIME=OffsetDateTime.parse("2025-02-07T14:30:00-05:00");
    static final LookupPolicy DEFAULT_LOOKUP=new LookupPolicy(6,Duration.ofHours(1),Duration.ofSeconds(2),Duration.ofSeconds(10));

    @BeforeAll static void makeCredential()throws Exception {
        archive=directory.resolve("fixture.p12");
        var command=List.of(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair",
                "-alias","fixture","-keyalg","RSA","-keysize","2048","-dname","CN=Synthetic issuance",
                "-validity","365","-storetype","PKCS12","-keystore",archive.toString(),"-storepass",PASSWORD,
                "-keypass",PASSWORD,"-noprompt");
        var process=new ProcessBuilder(command).redirectErrorStream(true).start();
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();fail("keytool timed out");}
        assertEquals(0,process.exitValue());
    }

    @BeforeEach void setup()throws Throwable {
        tenant=UUID.randomUUID();other=UUID.randomUUID();issuer=UUID.randomUUID();point=UUID.randomUUID();
        taxId="01"+String.format(Locale.ROOT,"%08d",new SecureRandom().nextLong(100_000_000L))+"001";
        caller=new CallerContext(tenant,"fixture-writer",Set.of("billing-writer"));
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(tenant,"Synthetic issuance",true)));
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(other,"Other",true)));
        VertxContextSupport.subscribeAndAwait(()->issuers.insert(new Issuer(issuer,tenant,taxId,"Synthetic issuer",null,"Cuenca",
                true,null,null,false,SriEnvironment.TEST,RecordStatus.ACTIVE,now,now)));
        UUID establishment=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(()->locations.insertEstablishment(new Establishment(establishment,tenant,issuer,
                "001","Fixture address",RecordStatus.ACTIVE,now,now)));
        VertxContextSupport.subscribeAndAwait(()->locations.insertPoint(new EmissionPoint(point,tenant,establishment,"002",null,
                RecordStatus.ACTIVE,now,now)));
        byte[] material=Files.readAllBytes(archive);char[] password=PASSWORD.toCharArray();
        try {certificate=VertxContextSupport.subscribeAndAwait(()->protector.protect(tenant,issuer,UUID.randomUUID(),material,password)
                .chain(certificates::replace)).id();}
        finally {Arrays.fill(material,(byte)0);Arrays.fill(password,'\0');}
        clock=new MutableClock(now.plusSeconds(10));
        coordinator=new IssuanceCoordinator(documents,issuance,jobs,artifacts,tx,clock);
        sri=new LoopbackSri();
        preparation=new FakePreparation();
        worker=new IssuanceWorker(coordinator,preparation,sri.gateway);
        runner=new JobRunner(jobs,clock,1,LEASE,5,Duration.ofSeconds(5),Duration.ofMinutes(5));
    }

    @AfterEach void cleanup(){
        FixtureIssuanceResource.waiterStarted=null;
        if(sri!=null)sri.close();
    }

    @Test void equivalentConcurrentCommandsAllocateOneDocumentJobAndReceptionAndReplayIgnoresChangedCredential()throws Throwable {
        var validations=new AtomicInteger();
        IssuanceValidation validate=(cmd,site)->{validations.incrementAndGet();return Uni.createFrom().item(cmd.businessData());};
        String key="concurrent-"+UUID.randomUUID();
        FiscalDocument first,second;
        try(var executor=Executors.newFixedThreadPool(2)){
            var start=new CountDownLatch(1);
            var a=executor.submit(()->{start.await();return acceptOnThread(command("12.50"),key,validate);});
            var b=executor.submit(()->{start.await();return acceptOnThread(command("12.500"),key,validate);});
            start.countDown();first=a.get(30,TimeUnit.SECONDS);second=b.get(30,TimeUnit.SECONDS);
        }
        assertEquals(first.identity().id(),second.identity().id());
        assertEquals(first.identity().accessKey(),second.identity().accessKey());
        assertEquals("000000001",first.identity().sequence());
        assertEquals(1,validations.get());
        assertEquals(1,VertxContextSupport.subscribeAndAwait(()->sequences.read(first.identity().series())));
        assertEquals(1,countJobs(first.identity().id(),ISSUANCE));
        assertEquals(1,countTenantDocuments());
        assertEquals(certificate,metadata(first).certificateId());

        var conflict=assertThrows(UseCaseFailure.class,()->accept(command("13.00"),key,validate));
        assertEquals("IDEMPOTENCY_CONFLICT",conflict.code());
        run();
        assertEquals(RECEIVED,document(first).state());
        assertEquals(1,sri.receptions.get());assertEquals(0,sri.lookups.get());
        assertEquals(1,preparation.signCalls.get());
        assertEquals(1,countJobs(first.identity().id(),AUTHORIZATION_LOOKUP));
        assertArrayEquals(artifact(first,SIGNED_XML),sri.lastReceipt());
        assertEquals(Phase.RECEIVED,metadata(first).phase());
        assertEquals(JobStatus.COMPLETED,issuanceJob(first).status());

        IssuanceValidation mustNotValidate=(cmd,site)->Uni.createFrom().failure(new AssertionError("Replay revalidated mutable configuration."));
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        VertxContextSupport.subscribeAndAwait(()->locations.updatePoint(tenant,site.establishment().id(),point,
                p->new EmissionPoint(p.id(),p.tenantId(),p.establishmentId(),p.code(),p.description(),
                        RecordStatus.INACTIVE,p.createdAt(),Instant.now())));
        assertEquals(first.identity().id(),accept(command("12.5"),key,mustNotValidate).identity().id());
        assertEquals("INACTIVE_LOCATION",assertThrows(UseCaseFailure.class,
                ()->accept(command("12.5"),"inactive-"+UUID.randomUUID(),validate)).code());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->certificates.deactivate(tenant,issuer,certificate)));
        assertEquals(first.identity().id(),accept(command("12.5"),key,mustNotValidate).identity().id());
        VertxContextSupport.subscribeAndAwait(()->locations.updatePoint(tenant,site.establishment().id(),point,
                p->new EmissionPoint(p.id(),p.tenantId(),p.establishmentId(),p.code(),p.description(),
                        RecordStatus.ACTIVE,p.createdAt(),Instant.now())));
        assertEquals("SIGNER_UNAVAILABLE",assertThrows(UseCaseFailure.class,
                ()->accept(command("12.5"),"new-"+UUID.randomUUID(),validate)).code());
        var missing=new IssuanceCommand(issuer,UUID.randomUUID(),DocumentType.INVOICE,LocalDate.of(2025,2,7),
                Map.of("amount",new BigDecimal("12.5")));
        assertEquals(UseCaseFailure.Kind.NOT_FOUND,assertThrows(UseCaseFailure.class,
                ()->accept(missing,"missing-"+UUID.randomUUID(),validate)).kind());
        var foreign=new CallerContext(other,"other-writer",Set.of("billing-writer"));
        assertEquals(UseCaseFailure.Kind.NOT_FOUND,assertThrows(UseCaseFailure.class,()->VertxContextSupport.subscribeAndAwait(
                ()->service.accept(foreign,command("12.5"),key,validate,Duration.ZERO))).kind());
        assertEquals(1,countTenantDocuments());assertEquals(1,sri.receptions.get());
    }

    @Test void failedAcceptanceAfterRealEnqueueRollsBackReservationSequenceDocumentAndJob()throws Throwable {
        JobRepository failAfterEnqueue=new JobRepository(){
            @Override public Uni<UUID> enqueue(UUID t,UUID d,JobKind k,String key,Instant due){
                return jobs.enqueue(t,d,k,key,due).chain(id->Uni.createFrom().failure(new IllegalStateException("rollback fixture")));
            }
            @Override public Uni<List<BillingJob>> claimDue(Set<JobKind> k,Instant n,Duration l,int b){throw new UnsupportedOperationException();}
            @Override public Uni<Optional<BillingJob>> findJob(UUID t,UUID id){throw new UnsupportedOperationException();}
            @Override public Uni<Set<JobStatus>> issuanceStatuses(UUID t,UUID id){throw new UnsupportedOperationException();}
            @Override public Uni<Optional<BillingJob>> lockIssuanceJob(UUID t,UUID id){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> cancelUnclaimed(BillingJob j){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> isCurrentClaim(BillingJob j,Instant n){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> lockCurrentClaim(BillingJob j,Instant n){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> lockOwnedClaim(BillingJob j){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> complete(BillingJob j,Instant n){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> defer(BillingJob j,Instant n,Instant d){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> fail(BillingJob j,Instant n,FailureCategory c,boolean r,RetryPolicy p){throw new UnsupportedOperationException();}
        };
        var failing=new IssuanceService(issuers,locations,certificates,protector,sequences,keys,documents,issuance,failAfterEnqueue,tx,
                Clock.systemUTC(),vertx);
        String key="rollback-"+UUID.randomUUID();
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(
                ()->failing.accept(caller,command("12.5"),key,validator(),Duration.ZERO)));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->issuance.findKey(tenant,issuer,DocumentType.INVOICE,
                CommandFingerprint.keyDigest(key))).isEmpty());
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
        assertEquals(0,countTenantDocuments());
        assertEquals(0,countTenantJobs());
        var accepted=accept(command("12.50"),key,validator());
        assertEquals("000000001",accepted.identity().sequence());
        run();
    }

    @Test void exhaustedIssuanceStopsPollingAndConcurrentManualRetriesKeepOneFiscalIdentity()throws Throwable{
        String key="technical-exhaustion-"+UUID.randomUUID();
        var accepted=accept(command("12.5"),key,validator());
        String location="/api/v1/documents/"+accepted.identity().id(),route=location+"/retry-issuance";
        String writer=OidcTokens.token(tenant,"billing-writer","valid"),admin=OidcTokens.token(tenant,"billing-admin","valid");
        given().auth().oauth2(writer).post(route).then().statusCode(409).body("code",equalTo("ISSUANCE_RETRY_NOT_ELIGIBLE"));
        preparation.beforeUnsigned=()->{throw new IllegalStateException("Synthetic transient local failure");};
        for(int failure=1;failure<=5;failure++){
            assertEquals(1,run().finalized());
            var job=issuanceJob(accepted);
            assertEquals(failure,job.failureCount());
            if(failure<5){
                assertEquals(JobStatus.QUEUED,job.status());assertEquals(PROCESSING,document(accepted).state());
                assertNull(metadata(accepted).reviewReason());
                clock.advance(Duration.between(clock.instant(),job.dueAt()));
            }
        }
        var exhausted=issuanceJob(accepted);
        assertEquals(JobStatus.EXHAUSTED,exhausted.status());assertEquals(FailureCategory.HANDLER_FAILURE,exhausted.lastFailure());
        assertNull(exhausted.claimToken());assertNull(exhausted.leaseUntil());
        assertEquals(REVIEW_REQUIRED,document(accepted).state());assertEquals(Phase.LOCAL_FAILURE,metadata(accepted).phase());
        assertEquals(ReviewReason.ISSUANCE_TECHNICAL_EXHAUSTED,metadata(accepted).reviewReason());
        assertFalse(metadata(accepted).receptionMayHaveStarted());
        assertEquals(0,run().claimed());assertEquals(0,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        assertEquals(0,sri.receptions.get());
        given().auth().oauth2(writer).get(location).then().statusCode(200).body("status",equalTo("REVIEW_REQUIRED"),
                "reviewReason",equalTo("Technical issuance retry budget exhausted before reception."));
        assertEquals(REVIEW_REQUIRED,accept(command("12.50"),key,validator()).state());
        assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));
        given().auth().oauth2(writer).post(location+"/reconcile").then().statusCode(409);
        given().auth().oauth2(OidcTokens.token(tenant,"billing-reader","valid")).post(route).then().statusCode(403);
        given().auth().oauth2(OidcTokens.token(other,"billing-writer","valid")).post(route).then().statusCode(404);
        given().auth().oauth2(writer).post("/api/v1/documents/"+UUID.randomUUID()+"/retry-issuance").then().statusCode(404);

        try(var executor=Executors.newFixedThreadPool(2)){
            var start=new CountDownLatch(1);
            var a=executor.submit(()->{start.await();return given().auth().oauth2(writer).post(route);});
            var b=executor.submit(()->{start.await();return given().auth().oauth2(admin).post(route);});
            start.countDown();
            for(var response:List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS)))
                response.then().statusCode(202).body("id",equalTo(accepted.identity().id().toString()),
                        "accessKey",equalTo(accepted.identity().accessKey()),"status",equalTo("QUEUED"))
                        .header("Location",endsWith(location));
        }
        var retried=outstandingIssuance(accepted);
        assertNotEquals(exhausted.id(),retried.id());assertEquals(0,retried.attemptCount());assertEquals(0,retried.failureCount());
        assertEquals(exhausted,lookupJob(exhausted.id()));assertEquals(2,countJobs(accepted.identity().id(),ISSUANCE));
        given().auth().oauth2(writer).post(route).then().statusCode(202);
        assertEquals(retried,outstandingIssuance(accepted));
        // This is not a never-claimed initial issuance, even though queued again.
        assertNotCancellable(writer,accepted);
        var history=VertxContextSupport.subscribeAndAwait(()->documents.history(tenant,accepted.identity().id()));
        assertEquals(List.of(QUEUED,PROCESSING,REVIEW_REQUIRED,QUEUED),history.stream().map(DocumentTransition::current).toList());
        assertEquals("issuance-job:EXHAUSTED",history.get(2).source());
        assertEquals("local-fixture-user",history.getLast().actor());
        assertEquals("manual-issuance-retry:ISSUANCE_TECHNICAL_EXHAUSTED",history.getLast().source());
        assertEquals(Phase.NOT_STARTED,metadata(accepted).phase());assertNull(metadata(accepted).reviewReason());
        assertEquals(accepted.identity(),accept(command("12.5"),key,validator()).identity());
        assertEquals(1,countTenantDocuments());
        assertEquals(1,VertxContextSupport.subscribeAndAwait(()->sequences.read(accepted.identity().series())));

        preparation.beforeUnsigned=null;
        run();
        var received=document(accepted);
        assertEquals(RECEIVED,received.state());assertEquals(accepted.identity(),received.identity());assertEquals(accepted.snapshot(),received.snapshot());
        assertEquals(certificate,metadata(accepted).certificateId());assertEquals(1,sri.receptions.get());
        assertEquals(JobStatus.COMPLETED,lookupJob(retried.id()).status());
        assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        given().auth().oauth2(writer).post(route).then().statusCode(409);
    }

    @Test void staleIssuanceFailureCannotReviewNewOwnerAndFailedJobRetryReusesSignedBytes()throws Throwable{
        var accepted=acceptNew();var old=claim(accepted);
        byte[] signed=prepareAndStore(accepted,old),unsigned=artifact(accepted,UNSIGNED_XML);
        clock.advance(LEASE.plusSeconds(1));
        // An expired claim is still outstanding, not eligible for a manual retry.
        assertEquals("ISSUANCE_RETRY_NOT_ELIGIBLE",assertThrows(UseCaseFailure.class,()->
                VertxContextSupport.subscribeAndAwait(()->retryService().request(caller,accepted.identity().id()))).code());
        var current=claim(accepted);
        assertEquals(old.id(),current.id());assertNotEquals(old.claimToken(),current.claimToken());
        assertFalse(terminalIssuanceFailure(old,true));
        assertEquals(PROCESSING,document(accepted).state());assertEquals(Phase.NOT_STARTED,metadata(accepted).phase());
        assertNull(metadata(accepted).reviewReason());assertEquals(current,issuanceJob(accepted));
        assertTrue(terminalIssuanceFailure(current,false));
        var failed=issuanceJob(accepted);
        assertEquals(JobStatus.FAILED,failed.status());assertEquals(REVIEW_REQUIRED,document(accepted).state());
        assertEquals(ReviewReason.ISSUANCE_TECHNICAL_FAILED,metadata(accepted).reviewReason());
        var queued=VertxContextSupport.subscribeAndAwait(()->retryService().request(caller,accepted.identity().id()));
        assertEquals(QUEUED,queued.state());assertEquals(accepted.identity(),queued.identity());
        assertEquals(accepted.snapshot(),queued.snapshot());assertEquals(certificate,metadata(accepted).certificateId());
        var fresh=claim(accepted);
        assertNotEquals(failed.id(),fresh.id());assertEquals(1,fresh.attemptCount());assertEquals(0,fresh.failureCount());
        assertEquals(PROCESSING,VertxContextSupport.subscribeAndAwait(()->retryService().request(caller,accepted.identity().id())).state());
        assertFalse(terminalIssuanceFailure(current,true));assertEquals(failed,lookupJob(failed.id()));
        assertEquals(IssuanceCoordinator.PermitKind.NO_OWNER,VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(current)).kind());
        assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(()->worker.handle(fresh)));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(fresh,clock.instant())));
        assertEquals(RECEIVED,document(accepted).state());assertArrayEquals(unsigned,artifact(accepted,UNSIGNED_XML));
        assertArrayEquals(signed,artifact(accepted,SIGNED_XML));assertArrayEquals(signed,sri.lastReceipt());
        assertEquals(1,preparation.signCalls.get());assertEquals(1,preparation.unsignedCalls.get());
        assertEquals(1,sri.receptions.get());assertEquals(fresh.claimToken(),metadata(accepted).receptionToken());
        assertEquals(2,countJobs(accepted.identity().id(),ISSUANCE));
    }

    @Test void retryDoesNotLockOutstandingIssuanceInReverseOrderAndLaterAcceptsOwnedExhaustion()throws Throwable{
        var accepted=acceptNew();var original=claim(accepted);
        clock.advance(LEASE.plusSeconds(1)); // still owned, although eligible for reclaim
        var jobLocked=new CountDownLatch(1);var releaseJob=new CompletableFuture<Void>();
        var policy=new RetryPolicy(1,Duration.ofSeconds(5),Duration.ofMinutes(5));
        try(var executor=Executors.newFixedThreadPool(2)){
            var finalizing=executor.submit(()->awaitOnThread(()->tx.inTransaction(()->jobs.lockOwnedClaim(original)
                    .chain(owned->{
                        assertTrue(owned);
                        return holdOnContext(owned,jobLocked,releaseJob);
                    }).chain(()->jobs.fail(original,clock.instant(),FailureCategory.HANDLER_FAILURE,true,policy)))));
            try{
                assertTrue(jobLocked.await(10,TimeUnit.SECONDS));
                // The worker owns the job lock and will next lock the
                // document. The retry command must see outstanding work
                // without waiting for that job lock while holding the document.
                var requesting=executor.submit(()->awaitOnThread(()->retryService().request(caller,accepted.identity().id())));
                var failure=assertThrows(ExecutionException.class,()->requesting.get(5,TimeUnit.SECONDS));
                assertEquals("ISSUANCE_RETRY_NOT_ELIGIBLE",assertInstanceOf(UseCaseFailure.class,failure.getCause()).code());
            }finally{releaseJob.complete(null);}
            assertTrue(finalizing.get(15,TimeUnit.SECONDS));
        }
        assertEquals(REVIEW_REQUIRED,document(accepted).state());assertEquals(JobStatus.EXHAUSTED,issuanceJob(accepted).status());
        assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(()->retryService().request(caller,accepted.identity().id())).state());
        run();assertEquals(RECEIVED,document(accepted).state());assertEquals(1,sri.receptions.get());
    }

    @Test void localPreparationReviewAndLegacyUnmarkedOrphansCanBeRetriedExplicitly()throws Throwable{
        var local=acceptNew();preparation.fail=true;run();
        assertEquals(REVIEW_REQUIRED,document(local).state());assertEquals(JobStatus.COMPLETED,issuanceJob(local).status());
        assertEquals(ReviewReason.INVALID_XML,metadata(local).reviewReason());
        assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(()->retryService().request(caller,local.identity().id())).state());
        preparation.fail=false;run();assertEquals(RECEIVED,document(local).state());
        assertEquals(2,countJobs(local.identity().id(),ISSUANCE));

        var legacy=acceptNew();var old=claim(legacy);
        // Model a row left behind by the prior implementation: the durable
        // terminal job update succeeded without a domain failure hook.
        QuarkusMock.installMockForType(new IssuanceCoordinator(documents,issuance,jobs,artifacts,tx,clock){
            @Override public Uni<Boolean> finalizeFailure(BillingJob job,Instant at,JobStatus status,FailureCategory category,
                                                           java.util.function.Supplier<Uni<Boolean>> update){
                return update.get();
            }
        },IssuanceCoordinator.class);
        assertTrue(terminalIssuanceFailure(old,true));
        QuarkusMock.installMockForType(coordinator,IssuanceCoordinator.class);
        assertEquals(PROCESSING,document(legacy).state());assertEquals(JobStatus.EXHAUSTED,issuanceJob(legacy).status());
        assertFalse(metadata(legacy).receptionMayHaveStarted());
        assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(()->retryService().request(caller,legacy.identity().id())).state());
        run();assertEquals(RECEIVED,document(legacy).state());assertEquals(2,countJobs(legacy.identity().id(),ISSUANCE));
        assertEquals(2,sri.receptions.get());assertEquals(2,countTenantDocuments());
    }

    @Test void exhaustedMarkedIssuanceHandsOffToLookupEvenAfterLostReceptionResponse()throws Throwable{
        var accepted=acceptNew();var original=claim(accepted);
        byte[] signed=prepareAndStore(accepted,original);
        assertEquals(IssuanceCoordinator.PermitKind.SEND,VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(original)).kind());
        var marker=metadata(accepted);
        // The receipt reached the simulator, but no local outcome transaction committed.
        sri.mode.set(LoopbackSri.Mode.CLOSE_AFTER_REQUEST);
        VertxContextSupport.subscribeAndAwait(()->sri.gateway.receive(SriEnvironment.TEST,accepted.identity().accessKey(),signed));
        assertEquals(1,sri.receptions.get());assertEquals(0,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        forceTerminalRollback();
        assertThrows(IllegalStateException.class,()->terminalIssuanceFailure(original,true));
        assertEquals(original,issuanceJob(accepted));assertEquals(marker,metadata(accepted));
        assertEquals(0,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        QuarkusMock.installMockForType(coordinator,IssuanceCoordinator.class);
        assertTrue(terminalIssuanceFailure(original,true));
        assertEquals(JobStatus.EXHAUSTED,issuanceJob(accepted).status());
        assertEquals(PROCESSING,document(accepted).state());assertEquals(Phase.UNCERTAIN,metadata(accepted).phase());
        assertEquals(marker.receptionStartedAt(),metadata(accepted).receptionStartedAt());assertEquals(marker.receptionToken(),metadata(accepted).receptionToken());
        assertEquals(ReviewReason.RECOVERY_AFTER_MARKER,metadata(accepted).reviewReason());
        assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        String writer=OidcTokens.token(tenant,"billing-writer","valid");
        given().auth().oauth2(writer).post("/api/v1/documents/"+accepted.identity().id()+"/retry-issuance").then().statusCode(409);
        assertEquals(0,run().claimed());
        sri.lookupResponse.set(key->authorizationReply(key,authorizationRecord("AUTORIZADO",accepted,signed)));
        runLookup(accepted,DEFAULT_LOOKUP,5);
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,sri.receptions.get());assertEquals(1,sri.lookups.get());
        assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));assertArrayEquals(signed,artifact(accepted,SIGNED_XML));
    }

    @Test void exhaustionAfterMarkerCoalescesLookupAndDoesNotReopenReviewedOrAuthorizedDocuments()throws Throwable{
        var accepted=acceptNew();var original=claim(accepted);byte[] signed=prepareAndStore(accepted,original);
        assertEquals(IssuanceCoordinator.PermitKind.SEND,VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(original)).kind());
        // Marker committed, even though the worker did not transmit.
        VertxContextSupport.subscribeAndAwait(()->lookupCoordinator(DEFAULT_LOOKUP).request(caller,accepted.identity().id()));
        sri.lookupResponse.set(key->authorizationReply(key));
        var policy=new LookupPolicy(2,Duration.ofHours(1),Duration.ofSeconds(2),Duration.ofSeconds(2));
        runLookup(accepted,policy,5);var lookup=outstandingLookup(accepted);var progress=cycle(lastLookupClaim.get());
        assertTrue(terminalIssuanceFailure(original,true));
        assertEquals(lookup,outstandingLookup(accepted));assertEquals(progress,cycle(lastLookupClaim.get()));
        assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        assertEquals(0,sri.receptions.get());
        clock.advance(Duration.ofSeconds(2));runLookup(accepted,policy,5);
        assertEquals(REVIEW_REQUIRED,document(accepted).state());
        given().auth().oauth2(OidcTokens.token(tenant,"billing-writer","valid"))
                .post("/api/v1/documents/"+accepted.identity().id()+"/retry-issuance").then().statusCode(409);
        assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));

        var reviewed=acceptNew();var reviewClaim=claim(reviewed);prepareAndStore(reviewed,reviewClaim);
        assertEquals(IssuanceCoordinator.PermitKind.SEND,VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(reviewClaim)).kind());
        VertxContextSupport.subscribeAndAwait(()->lookupCoordinator(DEFAULT_LOOKUP).request(caller,reviewed.identity().id()));
        runLookup(reviewed,new LookupPolicy(1,Duration.ofHours(1),Duration.ofSeconds(2),Duration.ofSeconds(2)),5);
        var reviewedState=document(reviewed);assertEquals(REVIEW_REQUIRED,reviewedState.state());
        assertTrue(terminalIssuanceFailure(reviewClaim,true));
        assertEquals(reviewedState,document(reviewed));assertEquals(1,countJobs(reviewed.identity().id(),AUTHORIZATION_LOOKUP));

        var finalDoc=acceptNew();var finalClaim=claim(finalDoc);byte[] finalSigned=prepareAndStore(finalDoc,finalClaim);
        assertEquals(IssuanceCoordinator.PermitKind.SEND,VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(finalClaim)).kind());
        var receipt=VertxContextSupport.subscribeAndAwait(()->sri.gateway.receive(SriEnvironment.TEST,finalDoc.identity().accessKey(),finalSigned));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->coordinator.applyReception(finalClaim,receipt)));
        sri.lookupResponse.set(key->authorizationReply(key,authorizationRecord("AUTORIZADO",finalDoc,finalSigned)));
        runLookup(finalDoc,DEFAULT_LOOKUP,5);var authorized=document(finalDoc);assertEquals(AUTHORIZED,authorized.state());
        assertTrue(terminalIssuanceFailure(finalClaim,true));
        assertEquals(authorized,document(finalDoc));assertEquals(1,countJobs(finalDoc.identity().id(),AUTHORIZATION_LOOKUP));
        assertEquals(1,sri.receptions.get());assertArrayEquals(signed,artifact(accepted,SIGNED_XML));
    }

    @Test void terminalIssuanceAndManualRetryRollBackTheirJobMetadataAndHistoryTogether()throws Throwable{
        var accepted=acceptNew();var original=claim(accepted);
        forceTerminalRollback();
        assertThrows(IllegalStateException.class,()->terminalIssuanceFailure(original,true));
        assertEquals(original,issuanceJob(accepted));assertEquals(PROCESSING,document(accepted).state());
        assertEquals(Phase.NOT_STARTED,metadata(accepted).phase());assertNull(metadata(accepted).reviewReason());
        assertEquals(2,countTenantRows("billing.document_transitions"));assertEquals(2,countTenantRows("billing.document_events"));
        QuarkusMock.installMockForType(coordinator,IssuanceCoordinator.class);
        assertTrue(terminalIssuanceFailure(original,true));
        var review=document(accepted);var reviewMeta=metadata(accepted);var exhausted=issuanceJob(accepted);
        assertEquals(REVIEW_REQUIRED,review.state());assertEquals(JobStatus.EXHAUSTED,exhausted.status());
        var failing=new IssuanceRetryService(failAfterTransition(),issuance,jobs,tx,clock);
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(()->failing.request(caller,accepted.identity().id())));
        assertEquals(review,document(accepted));assertEquals(reviewMeta,metadata(accepted));assertEquals(exhausted,issuanceJob(accepted));
        assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));
        assertEquals(3,countTenantRows("billing.document_transitions"));assertEquals(3,countTenantRows("billing.document_events"));
        VertxContextSupport.subscribeAndAwait(()->retryService().request(caller,accepted.identity().id()));
        run();assertEquals(RECEIVED,document(accepted).state());assertEquals(1,sri.receptions.get());
    }

    @Test void incompatibleFiscalIssuerRucIsRejectedBeforeNumberOrEnqueue()throws Throwable {
        UUID badIssuer=UUID.randomUUID(),badEstablishment=UUID.randomUUID(),badPoint=UUID.randomUUID();
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        // Master identity accepts a 13-digit configured value; the selected
        // fiscal schema separately requires the issuer's final 001.
        VertxContextSupport.subscribeAndAwait(()->issuers.insert(new Issuer(badIssuer,tenant,"0100000000002","Synthetic incompatible issuer",
                null,"Cuenca",true,null,null,false,SriEnvironment.TEST,RecordStatus.ACTIVE,now,now)));
        VertxContextSupport.subscribeAndAwait(()->locations.insertEstablishment(new Establishment(badEstablishment,tenant,badIssuer,
                "010","Fixture address",RecordStatus.ACTIVE,now,now)));
        VertxContextSupport.subscribeAndAwait(()->locations.insertPoint(new EmissionPoint(badPoint,tenant,badEstablishment,"001",null,
                RecordStatus.ACTIVE,now,now)));
        byte[] material=Files.readAllBytes(archive);char[] password=PASSWORD.toCharArray();
        try{VertxContextSupport.subscribeAndAwait(()->protector.protect(tenant,badIssuer,UUID.randomUUID(),material,password)
                .chain(certificates::replace));}
        finally{Arrays.fill(material,(byte)0);Arrays.fill(password,'\0');}
        var command=new IssuanceCommand(badIssuer,badPoint,DocumentType.INVOICE,LocalDate.of(2025,2,7),Map.of("amount",new BigDecimal("12.50")));
        String key="bad-issuer-"+UUID.randomUUID();
        var failure=assertThrows(UseCaseFailure.class,()->VertxContextSupport.subscribeAndAwait(()->
                service.accept(caller,command,key,validator(),Duration.ZERO)));
        assertEquals("FISCAL_VALIDATION_FAILED",failure.code());
        assertEquals("issuerId",failure.errors().getFirst().field());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->issuance.findKey(tenant,badIssuer,DocumentType.INVOICE,
                CommandFingerprint.keyDigest(key))).isEmpty());
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,badPoint)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,sri.receptions.get());
    }

    @Test void processLossAfterUncertainReceptionDoesNotTransmitAgain()throws Throwable {
        var accepted=acceptNew();
        var original=claim(accepted);
        assertEquals(PROCESSING,document(accepted).state());
        var signed=prepareAndStore(accepted,original);
        var permit=VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(original));
        assertEquals(IssuanceCoordinator.PermitKind.SEND,permit.kind());
        assertArrayEquals(signed,permit.signedBytes());
        assertEquals(original.claimToken(),metadata(accepted).receptionToken());
        sri.mode.set(LoopbackSri.Mode.CLOSE_AFTER_REQUEST);
        var uncertain=assertInstanceOf(SriGateway.Failure.class,VertxContextSupport.subscribeAndAwait(
                ()->sri.gateway.receive(SriEnvironment.TEST,accepted.identity().accessKey(),permit.signedBytes())));
        assertTrue(uncertain.receptionMayHaveHappened());
        assertEquals(1,sri.receptions.get());
        // Simulate process death here: no outcome transaction or job completion.
        assertEquals(Phase.MARKED,metadata(accepted).phase());
        assertEquals(JobStatus.CLAIMED,issuanceJob(accepted).status());
        clock.advance(Duration.ofSeconds(61));
        run();run();
        assertEquals(1,sri.receptions.get(),"Recovery must never transmit the same marked receipt twice.");
        assertEquals(0,sri.lookups.get(),"Issuance only enqueues the authorization lookup.");
        assertEquals(1,preparation.signCalls.get());
        assertArrayEquals(signed,artifact(accepted,SIGNED_XML));
        assertArrayEquals(signed,sri.lastReceipt());
        assertEquals(original.claimToken(),metadata(accepted).receptionToken());
        assertEquals(Phase.UNCERTAIN,metadata(accepted).phase());
        assertEquals(ReviewReason.RECOVERY_AFTER_MARKER,metadata(accepted).reviewReason());
        assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        var job=issuanceJob(accepted);
        assertEquals(JobStatus.COMPLETED,job.status());assertEquals(2,job.attemptCount());assertEquals(0,job.failureCount());
        assertFalse(VertxContextSupport.subscribeAndAwait(()->jobs.complete(original,clock.instant())));
    }

    private static final LookupPolicy ONE_LOOKUP = new LookupPolicy(1, Duration.ofHours(1), Duration.ofSeconds(2), Duration.ofSeconds(2));

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void controlledResubmissionRecoversOneSignedInvoice(boolean firstSendReachedSri) throws Throwable {
        String writer = OidcTokens.token(tenant, "billing-writer", "valid");
        var body = invoiceFixture("invoice-zero.json");
        var invoice = postInvoice(writer, "original-invoice", body);
        var original = claim(invoice);
        var unsigned = VertxContextSupport.subscribeAndAwait(() -> realPreparation.unsigned(invoice));
        VertxContextSupport.subscribeAndAwait(() -> coordinator.storePrepared(original, UNSIGNED_XML, unsigned));
        var signed = VertxContextSupport.subscribeAndAwait(() -> realPreparation.sign(invoice, certificate, unsigned));
        VertxContextSupport.subscribeAndAwait(() -> realPreparation.validateSigned(invoice, signed));
        VertxContextSupport.subscribeAndAwait(() -> coordinator.storePrepared(original, SIGNED_XML, signed));
        var permit = VertxContextSupport.subscribeAndAwait(() -> coordinator.authorizeSend(original));
        assertArrayEquals(signed, permit.signedBytes());
        String key = invoice.identity().accessKey();
        if (firstSendReachedSri) {
            sri.mode.set(LoopbackSri.Mode.REGISTER_THEN_DROP);
            assertInstanceOf(SriGateway.Failure.class, VertxContextSupport.subscribeAndAwait(
                    () -> sri.gateway.receive(SriEnvironment.TEST, key, permit.signedBytes())));
        }
        // Process disappears after the first marker. SRI registration can precede visibility in authorization.
        clock.advance(LEASE.plusSeconds(1));
        run();
        sri.lookupResponse.set(queried -> authorizationReply(queried));
        runLookup(invoice, ONE_LOOKUP, 5);
        assertEquals(REVIEW_REQUIRED, document(invoice).state());
        assertEquals(firstSendReachedSri ? 1 : 0, sri.receptions.get());
        String route = "/api/v1/documents/" + invoice.identity().id() + "/resubmit";
        String op = "recover-invoice";
        given().auth().oauth2(OidcTokens.token(other,"billing-admin","valid")).header("Idempotency-Key",op).post(route).then().statusCode(404);
        given().auth().oauth2(OidcTokens.token(tenant,"billing-reader","valid")).header("Idempotency-Key",op).post(route).then().statusCode(403);
        given().auth().oauth2(writer).post(route).then().statusCode(400);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            Callable<Integer> request = () -> {
                start.await();
                return given().auth().oauth2(writer).header("Idempotency-Key",op).post(route).statusCode();
            };
            var a = pool.submit(request);
            var b = pool.submit(request);
            start.countDown();
            assertEquals(202, a.get(15,TimeUnit.SECONDS));
            assertEquals(202, b.get(15,TimeUnit.SECONDS));
        }
        given().auth().oauth2(writer).header("Idempotency-Key","another-command").post(route).then().statusCode(409);
        assertEquals(2, countJobs(invoice.identity().id(), AUTHORIZATION_LOOKUP));
        sri.mode.set(LoopbackSri.Mode.REGISTER_ONCE);
        runLookup(invoice, ONE_LOOKUP, 5, true);
        assertEquals(firstSendReachedSri ? 2 : 1, sri.receptions.get());
        assertEquals(1, sri.registrations.size());
        for (byte[] transmitted : sri.received) assertArrayEquals(signed, transmitted);
        assertArrayEquals(signed, sri.registrations.get(key));
        assertEquals(original.claimToken(), metadata(invoice).receptionToken());
        assertEquals(firstSendReachedSri ? REVIEW_REQUIRED : RECEIVED, document(invoice).state());
        // The next observation comes from the one fiscal registration in the simulated SRI.
        sri.lookupResponse.set(queried -> authorizationReply(queried, authorizationRecord("AUTORIZADO", invoice, sri.registrations.get(queried))));
        clock.advance(Duration.ofSeconds(2));
        runLookup(invoice, ONE_LOOKUP, 5);
        assertEquals(AUTHORIZED, document(invoice).state());
        given().auth().oauth2(writer).header("Idempotency-Key",op).post(route).then().statusCode(202);
        given().auth().oauth2(writer).header("Idempotency-Key","after-authorization").post(route).then().statusCode(409);
        assertEquals(invoice.identity(), postInvoice(writer, "original-invoice", body).identity());
        assertEquals(1, countTenantDocuments());
        assertEquals(1, countJobs(invoice.identity().id(), ISSUANCE));
        assertEquals(1, authorizedArtifactCount(invoice));
        assertEquals(1, countJobs(invoice.identity().id(), RIDE_RENDER));
        assertEquals(2, countJobs(invoice.identity().id(), AUTHORIZATION_LOOKUP));
    }

    private FiscalDocument reviewedUncertainDocument() throws Throwable {
        var doc = acceptNew();
        sri.mode.set(LoopbackSri.Mode.CLOSE_AFTER_REQUEST);
        run();
        sri.lookupResponse.set(queried -> authorizationReply(queried));
        runLookup(doc, ONE_LOOKUP, 5);
        assertEquals(REVIEW_REQUIRED, document(doc).state());
        return doc;
    }

    private ReceptionResubmission resubmissionService() {
        return new ReceptionResubmission(documents, issuance, lookupProgress, jobs, artifacts, tx, clock);
    }

    @Test void controlledResubmissionUsesExistingAuthorizationWithoutASecondTransmission() throws Throwable {
        var doc = reviewedUncertainDocument();
        String record = authorizationRecord("AUTORIZADO", doc, artifact(doc, SIGNED_XML));
        VertxContextSupport.subscribeAndAwait(() -> resubmissionService().request(caller, doc.identity().id(), "recover"));
        sri.lookupResponse.set(key -> authorizationReply(key, record));
        runLookup(doc, ONE_LOOKUP, 5, true);
        assertEquals(1, sri.receptions.get());
        assertEquals(AUTHORIZED, document(doc).state());
        assertNull(cycle(lastLookupClaim.get()).resendStartedAt());
    }

    @Test void controlledResubmissionLeaseRecoveryConsumesPermitOnceAndRequiresANewCommand() throws Throwable {
        var doc = reviewedUncertainDocument();
        var recovery = resubmissionService();
        VertxContextSupport.subscribeAndAwait(() -> recovery.request(caller, doc.identity().id(), "command-one"));
        var claim = claimLookup(doc);
        var empty = VertxContextSupport.subscribeAndAwait(() -> sri.gateway.authorize(SriEnvironment.TEST, doc.identity().accessKey()));
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> recovery.permit(claim, doc.identity(), empty)).isPresent());
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> recovery.permit(claim, doc.identity(), empty)).isEmpty());
        // Crash before the socket write. An expired claim resumes polling and cannot spend the same permit.
        clock.advance(LEASE.plusSeconds(1));
        runLookup(doc, ONE_LOOKUP, 5, true);
        assertEquals(JobStatus.COMPLETED, lookupJob(claim.id()).status());
        VertxContextSupport.subscribeAndAwait(() -> recovery.request(caller, doc.identity().id(), "command-one"));
        assertEquals(2, countJobs(doc.identity().id(), AUTHORIZATION_LOOKUP));
        assertEquals(1, sri.receptions.get());
        VertxContextSupport.subscribeAndAwait(() -> recovery.request(caller, doc.identity().id(), "command-two"));
        sri.mode.set(LoopbackSri.Mode.REGISTER_ONCE);
        runLookup(doc, DEFAULT_LOOKUP, 5, true);
        assertEquals(2, sri.receptions.get());
        assertEquals(RECEIVED, document(doc).state());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"43", "45", "70"})
    void controlledResubmissionStopsOnRegisteredOrProcessingReceipt(String code) throws Throwable {
        var doc = reviewedUncertainDocument();
        var recovery = resubmissionService();
        VertxContextSupport.subscribeAndAwait(() -> recovery.request(caller, doc.identity().id(), "recover"));
        sri.mode.set(LoopbackSri.Mode.KEY_REGISTERED);
        sri.registrationCode.set(code);
        runLookup(doc, ONE_LOOKUP, 5, true);
        clock.advance(Duration.ofSeconds(2));
        runLookup(doc, ONE_LOOKUP, 5, true);
        assertEquals(REVIEW_REQUIRED, document(doc).state());
        var conflict = assertThrows(UseCaseFailure.class, () -> VertxContextSupport.subscribeAndAwait(
                () -> recovery.request(caller, doc.identity().id(), "do-not-send-again")));
        assertEquals("RESUBMISSION_NOT_ELIGIBLE", conflict.code());
        assertEquals(2, sri.receptions.get());
        assertEquals(0, authorizedArtifactCount(doc));
    }

    @Test void controlledResubmissionNeverSendsAfterProcessingEvidenceOrLookupFailure() throws Throwable {
        var invoice = reviewedUncertainDocument();
        var service = resubmissionService();
        VertxContextSupport.subscribeAndAwait(() -> service.request(caller, invoice.identity().id(), "manual-recovery"));
        sri.lookupResponse.set(queried -> null);
        runLookup(invoice, DEFAULT_LOOKUP, 5, true);
        assertEquals(1, sri.receptions.get());
        clock.advance(Duration.ofSeconds(5));
        sri.lookupResponse.set(queried -> authorizationReply(queried, "<autorizacion><estado>EN PROCESO</estado></autorizacion>"));
        runLookup(invoice, DEFAULT_LOOKUP, 5, true);
        clock.advance(Duration.ofSeconds(10));
        sri.lookupResponse.set(queried -> authorizationReply(queried));
        runLookup(invoice, DEFAULT_LOOKUP, 5, true);
        assertEquals(1, sri.receptions.get(), "Positive SRI evidence survives a later empty response");
    }

    @Test void crashBeforeMarkerReusesSignedArtifactAndCrashBetweenMarkerAndSendSchedulesLookup()throws Throwable {
        var before=acceptNew();var old=claim(before);
        byte[] signed=prepareAndStore(before,old);
        assertNull(metadata(before).receptionStartedAt());
        clock.advance(Duration.ofSeconds(61));
        run();
        assertEquals(1,sri.receptions.get());assertEquals(1,preparation.signCalls.get());
        assertArrayEquals(signed,sri.lastReceipt());
        assertEquals(RECEIVED,document(before).state());

        var marked=acceptNew();var owner=claim(marked);
        prepareAndStore(marked,owner);
        assertEquals(IssuanceCoordinator.PermitKind.SEND,VertxContextSupport.subscribeAndAwait(
                ()->coordinator.authorizeSend(owner)).kind());
        // The marker is committed, but the process disappears before sending.
        clock.advance(Duration.ofSeconds(61));
        run();run();
        assertEquals(1,sri.receptions.get(),"The second marked document is not sent by recovery.");
        assertEquals(2,preparation.signCalls.get());
        assertEquals(Phase.UNCERTAIN,metadata(marked).phase());
        assertEquals(1,countJobs(marked.identity().id(),AUTHORIZATION_LOOKUP));
    }

    @Test void expiredWorkerAbandonsUnpreparedClaimAndNextWorkerCanSendOnce()throws Throwable {
        var accepted=acceptNew();
        preparation.beforeUnsigned=()->{preparation.beforeUnsigned=null;clock.advance(Duration.ofSeconds(61));};
        var first=run();
        assertEquals(1,first.lostAtFinalization());
        assertEquals(JobStatus.CLAIMED,issuanceJob(accepted).status());
        assertNull(metadata(accepted).receptionStartedAt());
        assertEquals(0,sri.receptions.get());
        run();run();
        assertEquals(1,sri.receptions.get());assertEquals(1,preparation.signCalls.get());
        assertEquals(JobStatus.COMPLETED,issuanceJob(accepted).status());
        assertEquals(2,issuanceJob(accepted).attemptCount());
    }

    @Test void replacedClaimCannotAuthorizeAndConcurrentPermitCasHasExactlyOneWinner()throws Throwable {
        var accepted=acceptNew();var expired=claim(accepted);
        byte[] signed=prepareAndStore(accepted,expired);
        clock.advance(Duration.ofSeconds(61));
        var replacement=claim(accepted);
        assertNotEquals(expired.claimToken(),replacement.claimToken());
        assertEquals(IssuanceCoordinator.PermitKind.NO_OWNER,VertxContextSupport.subscribeAndAwait(
                ()->coordinator.authorizeSend(expired)).kind());
        IssuanceCoordinator.Permit a,b;
        try(var executor=Executors.newFixedThreadPool(2)){
            var start=new CountDownLatch(1);
            var first=executor.submit(()->{start.await();return permitOnThread(replacement);});
            var second=executor.submit(()->{start.await();return permitOnThread(replacement);});
            start.countDown();
            a=first.get(20,TimeUnit.SECONDS);b=second.get(20,TimeUnit.SECONDS);
        }
        assertEquals(Set.of(IssuanceCoordinator.PermitKind.SEND,IssuanceCoordinator.PermitKind.ALREADY_MARKED),
                Set.of(a.kind(),b.kind()));
        var winner=a.kind()==IssuanceCoordinator.PermitKind.SEND?a:b;
        assertArrayEquals(signed,winner.signedBytes());
        assertEquals(replacement.claimToken(),metadata(accepted).receptionToken());
        var response=VertxContextSupport.subscribeAndAwait(()->sri.gateway.receive(
                SriEnvironment.TEST,accepted.identity().accessKey(),winner.signedBytes()));
        assertFalse(VertxContextSupport.subscribeAndAwait(()->coordinator.applyReception(expired,response)));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->coordinator.applyReception(replacement,response)));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(replacement,clock.instant())));
        run();
        assertEquals(1,sri.receptions.get());assertEquals(RECEIVED,document(accepted).state());
    }

    @Test void transportAndDuplicateKeyAreUncertainWhileDocumentedReturnIsRejected()throws Throwable {
        sri.mode.set(LoopbackSri.Mode.CLOSE_AFTER_REQUEST);
        var uncertain=acceptNew();run();
        assertEquals(Phase.UNCERTAIN,metadata(uncertain).phase());
        assertEquals(ReviewReason.RECEPTION_UNCERTAIN,metadata(uncertain).reviewReason());
        assertEquals(PROCESSING,document(uncertain).state());
        assertEquals(1,countJobs(uncertain.identity().id(),AUTHORIZATION_LOOKUP));

        sri.mode.set(LoopbackSri.Mode.KEY_REGISTERED);
        var duplicate=acceptNew();run();
        assertEquals(ReviewReason.RECEPTION_KEY_RECONCILIATION,metadata(duplicate).reviewReason());
        assertEquals("43",metadata(duplicate).receptionMessages().getFirst().code());
        assertEquals(1,countJobs(duplicate.identity().id(),AUTHORIZATION_LOOKUP));
        assertEquals(PROCESSING,document(duplicate).state());

        sri.mode.set(LoopbackSri.Mode.RETURNED);
        var rejected=acceptNew();run();
        assertEquals(REJECTED,document(rejected).state());
        assertEquals("35",document(rejected).sriMessages().getFirst().code());
        assertEquals(Phase.RETURNED,metadata(rejected).phase());
        assertEquals(0,countJobs(rejected.identity().id(),AUTHORIZATION_LOOKUP));
        run();
        assertEquals(3,sri.receptions.get());assertEquals(0,sri.lookups.get());
    }

    @Test void cancellationBeforeClaimAndPreparationFailureNeverSend()throws Throwable {
        String key="cancelled-"+UUID.randomUUID();
        var accepted=accept(command("12.5"),key,validator());
        var cancel=new TransitionCommand(TransitionCommand.Signal.CANCEL_LOCAL,null,null,List.of(),"fixture-writer",
                "fixture-local-cancel",clock.instant());
        assertEquals(DocumentRepository.Outcome.APPLIED,VertxContextSupport.subscribeAndAwait(()->documents.transition(
                tenant,accepted.identity().id(),0,QUEUED,cancel)).outcome());
        run();
        assertEquals(CANCELLED,document(accepted).state());
        assertEquals(accepted.identity().id(),accept(command("12.50"),key,validator()).identity().id());
        assertEquals(0,sri.receptions.get());
        assertNull(metadata(accepted).receptionStartedAt());
        assertEquals(JobStatus.COMPLETED,issuanceJob(accepted).status());

        var failing=acceptNew();
        preparation.fail=true;run();run();
        assertEquals(REVIEW_REQUIRED,document(failing).state());
        assertEquals(Phase.LOCAL_FAILURE,metadata(failing).phase());
        assertEquals(ReviewReason.INVALID_XML,metadata(failing).reviewReason());
        assertEquals(JobStatus.COMPLETED,issuanceJob(failing).status());
        assertEquals(0,sri.receptions.get());assertEquals(0,countJobs(failing.identity().id(),AUTHORIZATION_LOOKUP));
        given().auth().oauth2(OidcTokens.token(tenant,"billing-writer","valid"))
                .post("/api/v1/documents/"+failing.identity().id()+"/reconcile").then().statusCode(409);
        assertEquals(0,countJobs(failing.identity().id(),AUTHORIZATION_LOOKUP));
    }

    @Test void httpContractAndBoundedWaitUseTheSameScopedStatusResource()throws Throwable {
        String token=OidcTokens.token(tenant,"billing-writer","valid"),foreign=OidcTokens.token(other,"billing-reader","valid");
        String key="http-"+UUID.randomUUID();
        String body=httpBody("12.50");
        var initial=given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key",key)
                .body(body).post("/api/v1/fixture-issuance").then().statusCode(202).body("status",equalTo("QUEUED")).extract();
        String id=initial.path("id");
        String location="/api/v1/documents/"+id;
        assertEquals(location,URI.create(initial.header("Location")).getPath());
        given().auth().oauth2(token).get(location).then().statusCode(200).body("id",equalTo(id),"documentType",equalTo("INVOICE"));
        given().auth().oauth2(foreign).get(location).then().statusCode(404);
        given().auth().oauth2(token).contentType("application/json").body(body).post("/api/v1/fixture-issuance")
                .then().statusCode(400).body("code",equalTo("IDEMPOTENCY_KEY_REQUIRED"));
        given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key",key)
                .body(httpBody("13")).post("/api/v1/fixture-issuance").then().statusCode(409).body("code",equalTo("IDEMPOTENCY_CONFLICT"));
        given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key","invalid-"+UUID.randomUUID())
                .body(httpBody("-1")).post("/api/v1/fixture-issuance").then().statusCode(422);
        long start=System.nanoTime();
        given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key",key).header("Prefer","wait=5")
                .body(body).post("/api/v1/fixture-issuance").then().statusCode(202).body("id",equalTo(id),"status",equalTo("QUEUED"))
                .header("Location",endsWith(location));
        assertTrue(Duration.ofNanos(System.nanoTime()-start).compareTo(Duration.ofSeconds(7))<0,"Wait must be bounded.");
        sri.mode.set(LoopbackSri.Mode.RETURNED);
        FixtureIssuanceResource.waiterStarted=new CountDownLatch(1);
        try(var executor=Executors.newSingleThreadExecutor()){
            var waiting=executor.submit(()->given().auth().oauth2(token).contentType("application/json")
                    .header("Idempotency-Key",key).header("Prefer","wait=5").body(body).post("/api/v1/fixture-issuance"));
            assertTrue(FixtureIssuanceResource.waiterStarted.await(5,TimeUnit.SECONDS));
            run();
            waiting.get(10,TimeUnit.SECONDS).then().statusCode(200).body("id",equalTo(id),"status",equalTo("REJECTED"));
        }
        assertEquals(1,sri.receptions.get());assertEquals(1,countTenantDocuments());
    }

    @Test void reconciliationZeroThenAuthorizationStoresOneExactWrapperAndPreservesTerminalFacts()throws Throwable{
        var accepted=receivedDocument();
        sri.lookupResponse.set(key->authorizationReply(key));
        runLookup(accepted,DEFAULT_LOOKUP,5);
        var first=lastLookupClaim.get();
        var pending=lastLookupResponse.get();
        var cycle=cycle(first);
        assertEquals(1,cycle.attemptCount());assertEquals(Outcome.PENDING,cycle.lastOutcome());
        assertEquals(first.dueAt(),cycle.startedAt());assertEquals(clock.instant(),cycle.lastAttemptAt());
        var deferred=lookupJob(first.id());
        assertEquals(JobStatus.QUEUED,deferred.status());assertEquals(clock.instant().plusSeconds(2),deferred.dueAt());
        assertEquals(0,deferred.failureCount());assertEquals(RECEIVED,document(accepted).state());
        // A manual request while an automatic lookup is outstanding does not
        // create a new job, bring its due time forward, or reset polling budget.
        VertxContextSupport.subscribeAndAwait(()->lookupCoordinator(DEFAULT_LOOKUP).request(caller,accepted.identity().id()));
        assertEquals(first.id(),outstandingLookup(accepted).id());assertEquals(cycle,cycle(first));
        assertEquals(deferred.dueAt(),lookupJob(first.id()).dueAt());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->artifacts.read(tenant,accepted.identity().id(),AUTHORIZED_XML)).isEmpty());
        clock.advance(Duration.ofSeconds(1));runLookup(accepted,DEFAULT_LOOKUP,5);assertEquals(1,sri.lookups.get());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        // Identical repeated finals, plus a valid pending record, are unambiguous.
        sri.lookupResponse.set(key->authorizationReply(key,"<autorizacion><estado>EN PROCESO</estado></autorizacion>",record,record));
        clock.advance(Duration.ofSeconds(1));runLookup(accepted,DEFAULT_LOOKUP,5);
        var finalClaim=lastLookupClaim.get();var reply=(SriGateway.AuthorizationReply)lastLookupResponse.get();
        var authorized=document(accepted);
        assertEquals(AUTHORIZED,authorized.state());
        assertEquals(accepted.identity().accessKey(),authorized.authorization().number());
        assertEquals(AUTHORIZATION_TIME,authorized.authorization().date());
        byte[] exact=reply.records().get(1).authorizationElement();
        assertArrayEquals(exact,artifact(accepted,AUTHORIZED_XML));
        assertEquals(Outcome.AUTHORIZED,cycle(finalClaim).lastOutcome());
        assertEquals(JobStatus.COMPLETED,lookupJob(finalClaim.id()).status());
        assertEquals(1,authorizedArtifactCount(accepted));
        assertEquals(1,countTenantDocuments());assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        assertEquals(1,VertxContextSupport.subscribeAndAwait(()->sequences.read(accepted.identity().series())));
        assertEquals(1,preparation.signCalls.get());assertEquals(1,sri.receptions.get());assertEquals(2,sri.lookups.get());
        assertEquals(List.of(accepted.identity().accessKey(),accepted.identity().accessKey()),sri.queriedKeys);
        var reconcile=lookupCoordinator(DEFAULT_LOOKUP);
        assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(
                ()->reconcile.apply(finalClaim,reply)));
        assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(
                ()->reconcile.apply(first,pending)));
        assertEquals(authorized,document(accepted));assertArrayEquals(exact,artifact(accepted,AUTHORIZED_XML));
        assertEquals(1,authorizedArtifactCount(accepted));assertEquals(Outcome.AUTHORIZED,cycle(finalClaim).lastOutcome());
        var history=VertxContextSupport.subscribeAndAwait(()->documents.history(tenant,accepted.identity().id()));
        assertEquals(1,history.stream().filter(event->event.current()==AUTHORIZED).count());
        assertEquals("billing-worker",history.getLast().actor());
    }

    @Test void reconciliationRejectsOnlyMatchingFinalEvidenceAndReviewsConflicts()throws Throwable{
        var rejected=receivedDocument();
        String rejection=authorizationRecord("NO AUTORIZADO",rejected,artifact(rejected,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,rejection));
        runLookup(rejected,DEFAULT_LOOKUP,5);
        assertEquals(REJECTED,document(rejected).state());
        assertEquals("60",document(rejected).sriMessages().getFirst().code());
        assertEquals("AUTHORIZATION",document(rejected).sriMessages().getFirst().origin());
        assertEquals(Outcome.REJECTED,cycle(lastLookupClaim.get()).lastOutcome());
        assertEquals(0,authorizedArtifactCount(rejected));

        var conflict=receivedDocument();byte[] conflictReceipt=artifact(conflict,SIGNED_XML);
        String a=authorizationRecord("AUTORIZADO",conflict,conflictReceipt),b=authorizationRecord("NO AUTORIZADO",conflict,conflictReceipt);
        sri.lookupResponse.set(key->authorizationReply(key,a,b));
        runLookup(conflict,DEFAULT_LOOKUP,5);
        assertEquals(REVIEW_REQUIRED,document(conflict).state());
        assertEquals(Outcome.CONFLICTING_FINALS,cycle(lastLookupClaim.get()).lastOutcome());assertEquals(0,authorizedArtifactCount(conflict));

        var mismatch=receivedDocument();
        byte[] wrongEnvironment=new String(artifact(mismatch,SIGNED_XML),StandardCharsets.UTF_8)
                .replace("<ambiente>1</ambiente>","<ambiente>2</ambiente>").getBytes(StandardCharsets.UTF_8);
        String wrong=authorizationRecord("AUTORIZADO",mismatch,wrongEnvironment);
        sri.lookupResponse.set(key->authorizationReply(key,wrong));
        runLookup(mismatch,DEFAULT_LOOKUP,5);
        assertEquals(REVIEW_REQUIRED,document(mismatch).state());
        assertEquals(Outcome.IDENTITY_MISMATCH,cycle(lastLookupClaim.get()).lastOutcome());
        assertEquals(0,authorizedArtifactCount(mismatch));assertEquals(3,sri.receptions.get());assertEquals(3,sri.lookups.get());
    }

    @Test void pendingBudgetExhaustsAndConcurrentManualRequestsResumeOneScopedLookup()throws Throwable{
        var accepted=receivedDocument();
        var policy=new LookupPolicy(2,Duration.ofHours(1),Duration.ofSeconds(2),Duration.ofSeconds(5));
        sri.lookupResponse.set(key->authorizationReply(key,"<autorizacion><estado>EN PROCESO</estado></autorizacion>"));
        runLookup(accepted,policy,5);
        var priorId=lastLookupClaim.get().id();clock.advance(Duration.ofSeconds(2));
        runLookup(accepted,policy,5);
        var exhausted=cycle(lastLookupClaim.get());
        assertEquals(priorId,exhausted.jobId());assertEquals(2,exhausted.attemptCount());assertEquals(Outcome.ATTEMPT_LIMIT,exhausted.lastOutcome());
        assertEquals(REVIEW_REQUIRED,document(accepted).state());assertEquals(JobStatus.COMPLETED,lookupJob(priorId).status());
        assertEquals(2,sri.lookups.get());assertEquals(0,authorizedArtifactCount(accepted));
        given().auth().oauth2(OidcTokens.token(tenant,"billing-reader","valid"))
                .get("/api/v1/documents/"+accepted.identity().id()).then().statusCode(200)
                .body("reviewReason",equalTo("Authorization lookup attempts exhausted."));

        String location="/api/v1/documents/"+accepted.identity().id(),url=location+"/reconcile";
        String writer=OidcTokens.token(tenant,"billing-writer","valid");
        String admin=OidcTokens.token(tenant,"billing-admin","valid");
        given().auth().oauth2(OidcTokens.token(other,"billing-writer","valid")).post(url).then().statusCode(404);
        given().auth().oauth2(OidcTokens.token(tenant,"billing-reader","valid")).post(url).then().statusCode(403);
        given().auth().oauth2(writer).post("/api/v1/documents/"+UUID.randomUUID()+"/reconcile").then().statusCode(404);
        assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        try(var executor=Executors.newFixedThreadPool(2)){
            var start=new CountDownLatch(1);
            var first=executor.submit(()->{start.await();return given().auth().oauth2(writer).post(url);});
            var second=executor.submit(()->{start.await();return given().auth().oauth2(admin).post(url);});
            start.countDown();
            var firstResponse=first.get(15,TimeUnit.SECONDS).then().statusCode(202).extract().response();
            var secondResponse=second.get(15,TimeUnit.SECONDS).then().statusCode(202).extract().response();
            assertEquals(location,URI.create(firstResponse.header("Location")).getPath());
            assertEquals(location,URI.create(secondResponse.header("Location")).getPath());
        }
        assertEquals(2,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        var queued=outstandingLookup(accepted);
        assertNotEquals(priorId,queued.id());assertEquals(0,queued.attemptCount());
        assertEquals(Outcome.QUEUED,cycle(queued).lastOutcome());
        assertEquals("local-fixture-user",cycle(queued).requestedBy());
        String authorized=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,authorized));
        runLookup(accepted,policy,5);
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,authorizedArtifactCount(accepted));
        assertEquals(1,cycle(lastLookupClaim.get()).attemptCount());assertEquals(Outcome.AUTHORIZED,cycle(lastLookupClaim.get()).lastOutcome());
        assertEquals("local-fixture-user",VertxContextSupport.subscribeAndAwait(
                ()->documents.history(tenant,accepted.identity().id())).getLast().actor());
        given().auth().oauth2(writer).post(url).then().statusCode(409);
        assertEquals(2,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        assertEquals(1,sri.receptions.get());assertEquals(3,sri.lookups.get());assertEquals(1,preparation.signCalls.get());
    }

    @Test void lookupElapsedTimeAndTechnicalFailureBudgetsAreDurable()throws Throwable{
        var elapsed=receivedDocument();
        var shortPolicy=new LookupPolicy(10,Duration.ofSeconds(3),Duration.ofSeconds(2),Duration.ofSeconds(5));
        sri.lookupResponse.set(key->authorizationReply(key));
        runLookup(elapsed,shortPolicy,5);
        clock.advance(Duration.ofSeconds(3));runLookup(elapsed,shortPolicy,5);
        assertEquals(REVIEW_REQUIRED,document(elapsed).state());assertEquals(Outcome.ELAPSED_LIMIT,cycle(lastLookupClaim.get()).lastOutcome());
        assertEquals(2,cycle(lastLookupClaim.get()).attemptCount());assertEquals(1,sri.lookups.get(),"No SOAP call after deadline.");

        var technical=receivedDocument();
        sri.lookupResponse.set(key->null); // the server consumes the lookup request, then closes the connection
        runLookup(technical,DEFAULT_LOOKUP,2);
        var claimed=lastLookupClaim.get();
        var queued=lookupJob(claimed.id());
        assertEquals(1,queued.failureCount());assertEquals(FailureCategory.TRANSPORT,queued.lastFailure());assertEquals(JobStatus.QUEUED,queued.status());
        assertEquals(clock.instant().plusSeconds(5),queued.dueAt());assertEquals(Outcome.TRANSPORT_FAILURE,cycle(claimed).lastOutcome());
        assertEquals(RECEIVED,document(technical).state());
        clock.advance(Duration.ofSeconds(5));runLookup(technical,DEFAULT_LOOKUP,2);
        var terminal=lookupJob(claimed.id());
        assertEquals(2,terminal.failureCount());assertEquals(JobStatus.EXHAUSTED,terminal.status());
        assertEquals(REVIEW_REQUIRED,document(technical).state());assertEquals(Outcome.TECHNICAL_EXHAUSTED,cycle(lastLookupClaim.get()).lastOutcome());
        assertEquals(2,cycle(lastLookupClaim.get()).attemptCount());assertEquals(0,authorizedArtifactCount(technical));
        assertEquals(2,sri.receptions.get());assertEquals(3,sri.lookups.get());
    }

    @Test void reclaimedLookupTokenIsFencedButSlowCurrentAuthorizationCanCommit()throws Throwable{
        var accepted=receivedDocument();var reconcile=lookupCoordinator(DEFAULT_LOOKUP);
        var first=claimLookup(accepted);
        sri.lookupResponse.set(key->authorizationReply(key));
        var pending=VertxContextSupport.subscribeAndAwait(()->sri.gateway.authorize(SriEnvironment.TEST,accepted.identity().accessKey()));
        clock.advance(Duration.ofSeconds(61));
        var current=claimLookup(accepted);
        assertEquals(first.id(),current.id());assertNotEquals(first.claimToken(),current.claimToken());
        assertInstanceOf(JobHandler.LostOwnership.class,VertxContextSupport.subscribeAndAwait(()->reconcile.apply(first,pending)));
        assertEquals(RECEIVED,document(accepted).state());assertEquals(2,cycle(current).attemptCount());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,record));
        var success=VertxContextSupport.subscribeAndAwait(()->sri.gateway.authorize(SriEnvironment.TEST,accepted.identity().accessKey()));
        clock.advance(Duration.ofSeconds(61)); // no replacement of the current token
        assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(()->reconcile.apply(current,success)));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(current,clock.instant())));
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,authorizedArtifactCount(accepted));
        assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(()->reconcile.apply(first,pending)));
        assertEquals(Outcome.AUTHORIZED,cycle(current).lastOutcome());assertEquals(1,sri.receptions.get());assertEquals(2,sri.lookups.get());
    }

    @Test void uncertainSubmissionReviewDoesNotRestartAutomaticBudgetOnIssuanceRecovery()throws Throwable{
        var accepted=acceptNew();var original=claim(accepted);var signed=prepareAndStore(accepted,original);
        var permit=VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(original));
        assertEquals(IssuanceCoordinator.PermitKind.SEND,permit.kind());assertArrayEquals(signed,permit.signedBytes());
        sri.mode.set(LoopbackSri.Mode.CLOSE_AFTER_REQUEST);
        var response=VertxContextSupport.subscribeAndAwait(()->sri.gateway.receive(SriEnvironment.TEST,accepted.identity().accessKey(),signed));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->coordinator.applyReception(original,response)));
        // Simulated process death before finalizing the original issuance claim.
        assertEquals(PROCESSING,document(accepted).state());
        sri.lookupResponse.set(key->authorizationReply(key));
        runLookup(accepted,new LookupPolicy(1,Duration.ofHours(1),Duration.ofSeconds(2),Duration.ofSeconds(2)),5);
        assertEquals(REVIEW_REQUIRED,document(accepted).state());
        clock.advance(Duration.ofSeconds(61));run();
        assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));assertEquals(1,sri.receptions.get());
        assertEquals(JobStatus.COMPLETED,issuanceJob(accepted).status());assertEquals(1,sri.lookups.get());
    }

    @Test void authorizationArtifactAndStateRollBackTogetherAndConflictingBytesAreNeverOverwritten()throws Throwable{
        var accepted=receivedDocument();var claim=claimLookup(accepted);
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,record));
        var response=VertxContextSupport.subscribeAndAwait(()->sri.gateway.authorize(SriEnvironment.TEST,accepted.identity().accessKey()));
        var failing=new AuthorizationLookupCoordinator(failAfterTransition(),issuance,jobs,lookupProgress,artifacts,tx,clock,DEFAULT_LOOKUP);
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(()->failing.apply(claim,response)));
        assertEquals(RECEIVED,document(accepted).state());assertEquals(0,authorizedArtifactCount(accepted));
        assertEquals(0,countJobs(accepted.identity().id(),RIDE_RENDER));
        assertEquals(Outcome.QUEUED,cycle(claim).lastOutcome());
        assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(()->lookupCoordinator(DEFAULT_LOOKUP).apply(claim,response)));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(claim,clock.instant())));
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,authorizedArtifactCount(accepted));
        assertEquals(1,countJobs(accepted.identity().id(),RIDE_RENDER));

        var inconsistent=receivedDocument();byte[] original="synthetic inconsistent artifact".getBytes(StandardCharsets.UTF_8);
        VertxContextSupport.subscribeAndAwait(()->artifacts.storeOnce(tenant,inconsistent.identity().id(),AUTHORIZED_XML,original));
        String different=authorizationRecord("AUTORIZADO",inconsistent,artifact(inconsistent,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,different));
        runLookup(inconsistent,DEFAULT_LOOKUP,5);
        assertEquals(REVIEW_REQUIRED,document(inconsistent).state());assertEquals(Outcome.ARTIFACT_CONFLICT,cycle(lastLookupClaim.get()).lastOutcome());
        assertArrayEquals(original,artifact(inconsistent,AUTHORIZED_XML));assertEquals(1,authorizedArtifactCount(inconsistent));
        assertEquals(2,sri.receptions.get());assertEquals(2,sri.lookups.get());
    }

    private DocumentRepository failAfterTransition(){
        return new DocumentRepository(){
            @Override public Uni<FiscalDocument> insert(FiscalDocument doc,String actor,String source){return documents.insert(doc,actor,source);}
            @Override public Uni<Optional<FiscalDocument>> findDocument(UUID t,UUID id){return documents.findDocument(t,id);}
            @Override public Uni<List<DocumentSummary>> search(UUID t,DocumentSearch filters,int limit){return documents.search(t,filters,limit);}
            @Override public Uni<Optional<FiscalDocument>> lockDocument(UUID t,UUID id){return documents.lockDocument(t,id);}
            @Override public Uni<Optional<FiscalDocument>> lockDocumentInStates(UUID t,UUID id,Set<DocumentState> states){return documents.lockDocumentInStates(t,id,states);}
            @Override public Uni<TransitionResult> transition(UUID t,UUID id,long version,DocumentState state,TransitionCommand command){
                return documents.transition(t,id,version,state,command).chain(result->Uni.createFrom().failure(new IllegalStateException("rollback fixture")));
            }
            @Override public Uni<List<DocumentTransition>> history(UUID t,UUID id){return documents.history(t,id);}
        };
    }

    private FiscalDocument receivedDocument()throws Throwable{
        var accepted=acceptNew();run();assertEquals(RECEIVED,document(accepted).state());return accepted;
    }
    private AuthorizationLookupCoordinator lookupCoordinator(LookupPolicy policy){
        return new AuthorizationLookupCoordinator(documents,issuance,jobs,lookupProgress,artifacts,tx,clock,policy);
    }
    private void runLookup(FiscalDocument accepted,LookupPolicy policy,int failureMax)throws Throwable{
        runLookup(accepted,policy,failureMax,false);
    }
    private void runLookup(FiscalDocument accepted,LookupPolicy policy,int failureMax,boolean allowResubmission)throws Throwable{
        var gateway=new SriGateway(){
            @Override public Uni<ReceptionOutcome> receive(SriEnvironment environment,String key,byte[] xml){
                if (allowResubmission) return sri.gateway.receive(environment,key,xml);
                return Uni.createFrom().failure(new AssertionError("Reconciliation must never receive."));
            }
            @Override public Uni<AuthorizationOutcome> authorize(SriEnvironment environment,String key){
                assertEquals(SriEnvironment.TEST,environment);assertEquals(accepted.identity().accessKey(),key);
                return sri.gateway.authorize(environment,key).invoke(lastLookupResponse::set);
            }
        };
        var lookup=new AuthorizationLookupWorker(lookupCoordinator(policy),gateway,resubmissionService());
        var unexpectedFailure = new AtomicReference<Throwable>();
        // All rows are disposable fixtures. In this shared test database, drain
        // unrelated due lookup jobs without SOAP to isolate each target fixture.
        var scoped=new JobHandler(){
            @Override public JobKind kind(){return AUTHORIZATION_LOOKUP;}
            @Override public Uni<Result> handle(BillingJob claim){
                if(!claim.tenantId().equals(tenant)||!claim.documentId().equals(accepted.identity().id()))
                    return Uni.createFrom().item(new Completed());
                lastLookupClaim.set(claim);return lookup.handle(claim).onFailure().invoke(unexpectedFailure::set);
            }
        };
        var lookupRunner=new JobRunner(jobs,clock,1000,LEASE,failureMax,Duration.ofSeconds(5),Duration.ofMinutes(5));
        VertxContextSupport.subscribeAndAwait(()->lookupRunner.runBatch(List.of(scoped)));
        if (allowResubmission && unexpectedFailure.get()!=null) throw unexpectedFailure.get();
    }
    private BillingJob claimLookup(FiscalDocument doc)throws Throwable{
        var claimed=VertxContextSupport.subscribeAndAwait(()->jobs.claimDue(Set.of(AUTHORIZATION_LOOKUP),clock.instant(),LEASE,1000));
        BillingJob wanted=null;
        for(var job:claimed){
            if(tenant.equals(job.tenantId())&&doc.identity().id().equals(job.documentId())){assertNull(wanted);wanted=job;}
            else assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(job,clock.instant())));
        }
        return Objects.requireNonNull(wanted,"Target lookup must be due.");
    }
    private LookupProgress cycle(BillingJob job)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->lookupProgress.find(job.tenantId(),job.documentId(),job.id())).orElseThrow();
    }
    private BillingJob lookupJob(UUID id)throws Throwable{return VertxContextSupport.subscribeAndAwait(()->jobs.findJob(tenant,id)).orElseThrow();}
    private BillingJob outstandingLookup(FiscalDocument doc)throws Throwable{
        UUID id=VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select id from billing.billing_jobs where tenant_id=:tenant and document_id=:doc and kind='AUTHORIZATION_LOOKUP' and status in ('QUEUED','CLAIMED')",UUID.class)
                        .setParameter("tenant",tenant).setParameter("doc",doc.identity().id()).getSingleResult())));
        return lookupJob(id);
    }
    private long authorizedArtifactCount(FiscalDocument doc)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->artifacts.listMetadata(tenant,doc.identity().id()))
                .stream().filter(a->a.kind()==AUTHORIZED_XML).count();
    }
    private static String authorizationReply(String key,String... records){
        return "<a:autorizacionComprobanteResponse xmlns:a=\"http://ec.gob.sri.ws.autorizacion\"><RespuestaAutorizacionComprobante>"+
                "<claveAccesoConsultada>"+key+"</claveAccesoConsultada><numeroComprobantes>"+records.length+
                "</numeroComprobantes><autorizaciones>"+String.join("",records)+"</autorizaciones></RespuestaAutorizacionComprobante></a:autorizacionComprobanteResponse>";
    }
    private static String authorizationRecord(String state,FiscalDocument doc,byte[] receipt){
        String metadata=state.equals("AUTORIZADO")?"<numeroAutorizacion>"+doc.identity().accessKey()+"</numeroAutorizacion><fechaAutorizacion>"+
                AUTHORIZATION_TIME.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)+"</fechaAutorizacion>":"";
        String messages=state.equals("NO AUTORIZADO")?"<mensaje><identificador>60</identificador><mensaje>Rechazo sintético</mensaje><tipo>ERROR</tipo></mensaje>":"";
        return "<autorizacion><estado>"+state+"</estado>"+metadata+"<ambiente>PRUEBAS</ambiente><comprobante><![CDATA["+
                new String(receipt,StandardCharsets.UTF_8)+"]]></comprobante><mensajes>"+messages+"</mensajes></autorizacion>";
    }

    @Test void invoicePreviewIsDeterministicReadOnlyAndRequiresNoCredential()throws Throwable{
        // Prove the preview overrides even a configured production environment.
        setIssuerEnvironment(SriEnvironment.PRODUCTION);
        assertTrue(VertxContextSupport.subscribeAndAwait(()->certificates.deactivate(tenant,issuer,certificate)));
        var body=invoiceFixture("invoice-zero.json");body.put("previewSequence","000000042");
        var token=OidcTokens.token(tenant,"billing-writer","valid");
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        var testSeries=FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST);
        var productionSeries=FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.PRODUCTION);
        String url="/api/v1/invoices/preview";

        // The actual production XML adapter compiles and validates the
        // original factura 1.1.0 schema. No test-only preview override.
        QuarkusMock.installMockForType(sri.gateway,SriGateway.class);
        byte[] first=given().auth().oauth2(token).contentType("application/json").body(json.writeValueAsString(body))
                .post(url).then().statusCode(200).contentType("application/xml").extract().asByteArray();
        byte[] second=given().auth().oauth2(token).contentType("application/json").body(json.writeValueAsString(body))
                .post(url).then().statusCode(200).extract().asByteArray();
        assertArrayEquals(first,second);
        var xml=xmlDocument(first);
        assertEquals("factura",xml.getDocumentElement().getTagName());
        assertEquals("1.1.0",xml.getDocumentElement().getAttribute("version"));
        assertEquals(0,xml.getElementsByTagNameNS("http://www.w3.org/2000/09/xmldsig#","Signature").getLength());
        assertEquals("1",xmlText(xml,"ambiente"));assertEquals("000000042",xmlText(xml,"secuencial"));
        String accessKey=xmlText(xml,"claveAcceso");
        assertEquals("00000000",accessKey.substring(39,47));assertEquals("01",accessKey.substring(8,10));
        assertTrue(com.astudillo.billing.numbering.domain.AccessKey.valid(accessKey));
        assertEquals("24.00",xmlText(xml,"precioTotalSinImpuesto"));assertEquals("1.00",xmlText(xml,"totalDescuento"));
        assertEquals("24.00",xmlText(xml,"importeTotal"));assertEquals("001-002-000000123",xmlText(xml,"guiaRemision"));
        assertEquals("Synthetic & test",((org.w3c.dom.Element)xml.getElementsByTagName("detAdicional").item(0)).getAttribute("valor"));
        assertEquals(3,xml.getElementsByTagName("campoAdicional").getLength());
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(testSeries)));
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(productionSeries)));
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,countTenantRows("billing.fiscal_artifacts"));
        assertEquals(0,countTenantRows("billing.issuance_keys"));assertEquals(0,sri.receptions.get());assertEquals(0,sri.lookups.get());
        given().auth().oauth2(OidcTokens.token(other,"billing-writer","valid")).contentType("application/json")
                .body(json.writeValueAsString(body)).post(url).then().statusCode(404);
        given().auth().oauth2(OidcTokens.token(tenant,"billing-reader","valid")).contentType("application/json")
                .body(json.writeValueAsString(body)).post(url).then().statusCode(403);

        // The same business input can be issued, with an allocated identity,
        // once a usable synthetic signing credential is configured.
        setIssuerEnvironment(SriEnvironment.TEST);rotateFixtureCredential();
        body.remove("previewSequence");
        String key="invoice-preview-then-issue-"+UUID.randomUUID();
        var accepted=postInvoice(token,key,body);
        assertEquals("000000001",accepted.identity().sequence());
        assertNotEquals(accessKey,accepted.identity().accessKey());
        runMappedInvoice(accepted);
        assertEquals(RECEIVED,document(accepted).state());
        assertEquals(1,sri.receptions.get());assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
        assertEquals(1,countTenantDocuments());assertEquals(1,VertxContextSupport.subscribeAndAwait(()->sequences.read(testSeries)));
        assertEquals(1,xmlDocument(artifact(accepted,SIGNED_XML)).getElementsByTagNameNS(
                "http://www.w3.org/2000/09/xmldsig#","Signature").getLength());
        assertArrayEquals(artifact(accepted,SIGNED_XML),sri.lastReceipt());
    }

    @Test void invoiceMixedRateMappingAndReplayUseExactValidatedSnapshot()throws Throwable{
        var token=OidcTokens.token(tenant,"billing-writer","valid");var body=invoiceFixture("invoice-mixed.json");
        String key="mixed-invoice-"+UUID.randomUUID();
        var accepted=postInvoice(token,key,body);
        assertEquals(DocumentType.INVOICE,accepted.identity().series().documentType());
        var data=accepted.snapshot().fiscalData();
        assertEquals(new BigDecimal("34.00"),data.get("subtotal"));assertEquals(new BigDecimal("35.50"),data.get("total"));
        byte[] bytes=VerifiedWireFixture.serialize(accepted,invoiceMapper);
        var xml=xmlDocument(bytes);
        assertEquals("34.00",xmlText(xml,"totalSinImpuestos"));assertEquals("35.50",xmlText(xml,"importeTotal"));
        var grouped=xml.getElementsByTagName("totalImpuesto");assertEquals(2,grouped.getLength());
        assertEquals("0",elementText((org.w3c.dom.Element)grouped.item(0),"codigoPorcentaje"));
        assertEquals("24.00",elementText((org.w3c.dom.Element)grouped.item(0),"baseImponible"));
        assertEquals("4",elementText((org.w3c.dom.Element)grouped.item(1),"codigoPorcentaje"));
        assertEquals("1.50",elementText((org.w3c.dom.Element)grouped.item(1),"valor"));
        assertEquals("BOOK-01",xmlText(xml,"codigoPrincipal"));
        assertEquals("ITEM-15",xml.getElementsByTagName("codigoPrincipal").item(1).getTextContent());
        assertEquals("30",xmlText(xml,"plazo"));assertEquals("dias",xmlText(xml,"unidadTiempo"));
        var equivalent=body.deepCopy();((ObjectNode)equivalent.path("lines").get(0)).put("unitPrice",new BigDecimal("12.5000"));
        assertEquals(accepted.identity().id(),postInvoice(token,key,equivalent).identity().id());
        assertEquals(1,countTenantDocuments());assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));
        var changed=body.deepCopy();((ObjectNode)changed.path("lines").get(0)).put("unitPrice",new BigDecimal("13"));
        given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key",key)
                .body(json.writeValueAsString(changed)).post("/api/v1/invoices").then().statusCode(409).body("code",equalTo("IDEMPOTENCY_CONFLICT"));
        // Run the actual schema/map/sign/validate worker with only a
        // local SOAP transport, and compare the retained exact bytes.
        runMappedInvoice(accepted);
        assertEquals(RECEIVED,document(accepted).state());
        assertEquals(1,sri.receptions.get());assertEquals(2,countTenantRows("billing.fiscal_artifacts"));
        assertArrayEquals(bytes,artifact(accepted,UNSIGNED_XML));
        assertArrayEquals(artifact(accepted,SIGNED_XML),sri.lastReceipt());
        byte[] signed=artifact(accepted,SIGNED_XML);
        VertxContextSupport.subscribeAndAwait(()->realPreparation.validateSigned(accepted,signed));
    }

    @Test void invalidInvoiceAmountsCodesAndTypesFailBeforeNumberingOrEnqueue()throws Throwable{
        var token=OidcTokens.token(tenant,"billing-writer","valid");var body=invoiceFixture("invoice-zero.json");
        var discount=body.deepCopy();((ObjectNode)discount.path("lines").get(0)).put("discount",new BigDecimal("26.00"));
        assertInvoiceError(token,discount,422,"lines[0].discount");
        var payment=body.deepCopy();((ObjectNode)payment.path("payments").get(0)).put("amount",new BigDecimal("23.00"));
        assertInvoiceError(token,payment,422,"payments");
        var rate=body.deepCopy();((ObjectNode)rate.path("lines").get(0).path("taxes").get(0)).put("rateCode","9999");
        assertInvoiceError(token,rate,422,"lines[0].taxes[0].rateCode");
        var wrongType=body.deepCopy();((ObjectNode)wrongType.path("lines").get(0)).put("quantity","2");
        assertInvoiceError(token,wrongType,422,"lines[0].quantity");
        var guide=body.deepCopy();guide.put("dispatchGuideNumber","1-2-3");assertInvoiceError(token,guide,422,"dispatchGuideNumber");
        var preview=body.deepCopy();preview.put("previewSequence","000000042");assertInvoiceError(token,preview,422,"previewSequence");
        var term=body.deepCopy();((ObjectNode)term.path("payments").get(0)).put("term",30);assertInvoiceError(token,term,422,"payments[0].term");
        given().auth().oauth2(token).contentType("application/json").body(json.writeValueAsString(body))
                .post("/api/v1/invoices").then().statusCode(400).body("code",equalTo("IDEMPOTENCY_KEY_REQUIRED"));
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,countTenantRows("billing.issuance_keys"));
        assertEquals(0,sri.receptions.get());assertEquals(0,countTenantRows("billing.fiscal_artifacts"));
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
                .body("paths.'/api/v1/invoices'.post.requestBody.content.'application/json'.example.buyer.legalName",equalTo("Synthetic Buyer"))
                .body("paths.'/api/v1/invoices/preview'.post.requestBody.content.'application/json'.example.previewSequence",equalTo("000000042"));
    }

    @Test void creditNotesPreserveExternalInvoiceAndUseTheirOwnSequenceAndDatedTax()throws Throwable{
        String route="/api/v1/credit-notes",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("credit-note-zero.json");String key="credit-"+UUID.randomUUID();
        assertEquals(0,countTenantDocuments());
        var accepted=postFiscalDocument(token,key,body,route);
        assertEquals(DocumentType.CREDIT_NOTE,accepted.identity().series().documentType());
        assertEquals("04",accepted.identity().accessKey().substring(8,10));assertEquals("000000001",accepted.identity().sequence());
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,creditMapper));
        assertEquals("notaCredito",xml.getDocumentElement().getTagName());assertEquals("1.1.0",xml.getDocumentElement().getAttribute("version"));
        assertEquals("19.00",xmlText(xml,"totalSinImpuestos"));assertEquals("19.00",xmlText(xml,"valorModificacion"));
        assertEquals("1.00",xmlText(xml,"descuento"));assertEquals("01",xmlText(xml,"codDocModificado"));
        assertEquals("001-002-000000123",xmlText(xml,"numDocModificado"));assertEquals("02/04/2026",xmlText(xml,"fechaEmisionDocSustento"));
        assertEquals("Return of one damaged unit",xmlText(xml,"motivo"));
        assertEquals("RETURN-01",xmlText(xml,"codigoInterno"));assertEquals("0002",xmlText(xml,"codigoAdicional"));
        assertEquals(0,xml.getElementsByTagName("codigoPrincipal").getLength());assertEquals(0,xml.getElementsByTagName("codigoAuxiliar").getLength());
        assertEquals(0,xml.getElementsByTagName("direccionComprador").getLength());assertEquals(3,xml.getElementsByTagName("campoAdicional").getLength());
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
        assertEquals(1,countTenantDocuments());
        runMappedDocument(accepted,creditMapper);assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(queried->authorizationReply(queried,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,authorizedArtifactCount(accepted));
        assertEquals(accepted.identity().id(),postFiscalDocument(token,key,body,route).identity().id());
        assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));assertEquals(1,sri.receptions.get());

        // Source date is in the pinned 15% period even though the adjustment
        // itself is later; no current-rate substitution or local invoice lookup.
        var taxed=postFiscalDocument(token,"taxed-credit-"+UUID.randomUUID(),invoiceFixture("credit-note-taxable.json"),route);
        assertEquals("000000002",taxed.identity().sequence());
        var taxXml=xmlDocument(VerifiedWireFixture.serialize(taxed,creditMapper));
        assertEquals("19.00",xmlText(taxXml,"totalSinImpuestos"));assertEquals("21.85",xmlText(taxXml,"valorModificacion"));
        assertEquals("4",xmlText(taxXml,"codigoPorcentaje"));assertEquals("15.00",xmlText(taxXml,"tarifa"));
        assertEquals("2.85",elementText((org.w3c.dom.Element)taxXml.getElementsByTagName("totalImpuesto").item(0),"valor"));
        assertEquals("07/02/2025",xmlText(taxXml,"fechaEmisionDocSustento"));
        runMappedDocument(taxed,creditMapper);assertEquals(RECEIVED,document(taxed).state());
        assertEquals(2,sri.receptions.get());assertEquals(2,countTenantDocuments());
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
    }

    @Test void invalidCreditReferencesReasonsAndMagnitudesNeverQueue()throws Throwable{
        String route="/api/v1/credit-notes",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("credit-note-zero.json");
        var number=body.deepCopy();((ObjectNode)number.path("modifiedDocument")).put("number","001-002-123");
        assertFiscalError(token,number,422,"modifiedDocument.number",route);
        var unsupported=body.deepCopy();((ObjectNode)unsupported.path("modifiedDocument")).put("typeCode","07");
        assertFiscalError(token,unsupported,422,"modifiedDocument.typeCode",route);
        var date=body.deepCopy();((ObjectNode)date.path("modifiedDocument")).put("issueDate","2026-04-31");
        assertFiscalError(token,date,422,"modifiedDocument.issueDate",route);
        var reason=body.deepCopy();reason.put("reason"," ");assertFiscalError(token,reason,422,"reason",route);
        var negative=body.deepCopy();((ObjectNode)negative.path("lines").get(0)).put("quantity",-2);
        assertFiscalError(token,negative,422,"lines[0].quantity",route);
        var missing=body.deepCopy();missing.remove("lines");assertFiscalError(token,missing,422,"lines",route);
        given().auth().oauth2(OidcTokens.token(other,"billing-writer","valid")).contentType("application/json")
                .header("Idempotency-Key","foreign-credit").body(json.writeValueAsString(body)).post(route).then().statusCode(404);
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,countTenantRows("billing.issuance_keys"));
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.CREDIT_NOTE,SriEnvironment.TEST))));
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
                .body("paths.'/api/v1/credit-notes'.post.requestBody.content.'application/json'.example.modifiedDocument.number",equalTo("001-002-000000123"));
    }

    @Test void debitNotesPreserveOrderedReasonsAndApplyDocumentTaxExactlyOnce()throws Throwable{
        String route="/api/v1/debit-notes",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("debit-note-zero.json");String key="debit-"+UUID.randomUUID();
        var accepted=postFiscalDocument(token,key,body,route);
        assertEquals(DocumentType.DEBIT_NOTE,accepted.identity().series().documentType());
        assertEquals("05",accepted.identity().accessKey().substring(8,10));assertEquals("000000001",accepted.identity().sequence());
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,debitMapper));
        assertEquals("notaDebito",xml.getDocumentElement().getTagName());assertEquals("1.0.0",xml.getDocumentElement().getAttribute("version"));
        assertEquals("12.30",xmlText(xml,"totalSinImpuestos"));assertEquals("12.30",xmlText(xml,"valorTotal"));
        assertEquals("001-002-000000123",xmlText(xml,"numDocModificado"));assertEquals("02/04/2026",xmlText(xml,"fechaEmisionDocSustento"));
        var reasons=xml.getElementsByTagName("motivo");assertEquals(2,reasons.getLength());
        assertEquals("Charge adjustment A",elementText((org.w3c.dom.Element)reasons.item(0),"razon"));
        assertEquals("10.10",elementText((org.w3c.dom.Element)reasons.item(0),"valor"));
        assertEquals("Charge adjustment B",elementText((org.w3c.dom.Element)reasons.item(1),"razon"));
        assertEquals("2.20",elementText((org.w3c.dom.Element)reasons.item(1),"valor"));
        assertEquals(1,xml.getElementsByTagName("impuesto").getLength());assertEquals(0,xml.getElementsByTagName("pago").getLength());
        assertEquals(accepted.identity().id(),postFiscalDocument(token,key,body,route).identity().id());
        assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));assertEquals(1,countTenantDocuments());
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
        runMappedDocument(accepted,debitMapper);assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(queried->authorizationReply(queried,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,authorizedArtifactCount(accepted));
        assertEquals(1,sri.receptions.get());

        var taxed=postFiscalDocument(token,"taxed-debit-"+UUID.randomUUID(),invoiceFixture("debit-note-taxable.json"),route);
        assertEquals("000000002",taxed.identity().sequence());assertEquals("07/02/2025",
                xmlText(xmlDocument(VerifiedWireFixture.serialize(taxed,debitMapper)),"fechaEmisionDocSustento"));
        var taxXml=xmlDocument(VerifiedWireFixture.serialize(taxed,debitMapper));
        assertEquals("12.30",xmlText(taxXml,"totalSinImpuestos"));assertEquals("14.15",xmlText(taxXml,"valorTotal"));
        var tax=(org.w3c.dom.Element)taxXml.getElementsByTagName("impuesto").item(0);
        assertEquals("4",elementText(tax,"codigoPorcentaje"));assertEquals("15.00",elementText(tax,"tarifa"));
        assertEquals("12.30",elementText(tax,"baseImponible"));assertEquals("1.85",elementText(tax,"valor"));
        runMappedDocument(taxed,debitMapper);assertEquals(RECEIVED,document(taxed).state());
        assertEquals(2,sri.receptions.get());assertEquals(2,countTenantDocuments());
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
    }

    @Test void invalidDebitReasonsReferencesAndTaxNeverAllocate()throws Throwable{
        String route="/api/v1/debit-notes",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("debit-note-zero.json");
        var empty=body.deepCopy();empty.putArray("reasons");assertFiscalError(token,empty,422,"reasons",route);
        var amount=body.deepCopy();((ObjectNode)amount.path("reasons").get(0)).put("amount",-1);
        assertFiscalError(token,amount,422,"reasons[0].amount",route);
        var tax=body.deepCopy();((ObjectNode)tax.path("taxes").get(0)).put("rateCode","9999");
        assertFiscalError(token,tax,422,"taxes[0].rateCode",route);
        var number=body.deepCopy();((ObjectNode)number.path("modifiedDocument")).put("number","001-002-000");
        assertFiscalError(token,number,422,"modifiedDocument.number",route);
        var base=body.deepCopy();((ObjectNode)base.path("taxes").get(0)).put("taxableBase",new BigDecimal("12.31"));
        assertFiscalError(token,base,422,"taxes[0].taxableBase",route);
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,countTenantRows("billing.issuance_keys"));
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.DEBIT_NOTE,SriEnvironment.TEST))));
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
                .body("paths.'/api/v1/debit-notes'.post.requestBody.content.'application/json'.example.reasons[0].description",equalTo("Charge adjustment A"));
    }

    @Test void withholdingGroupsSourceTaxesWithholdingRowsAndPaymentsWithoutDuplicatingTotals()throws Throwable{
        String route="/api/v1/withholding-certificates",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("withholding-domestic.json");String key="withholding-"+UUID.randomUUID();
        var accepted=postFiscalDocument(token,key,body,route);
        assertEquals(DocumentType.WITHHOLDING_CERTIFICATE,accepted.identity().series().documentType());
        assertEquals("07",accepted.identity().accessKey().substring(8,10));
        assertEquals(new BigDecimal("15.60"),accepted.snapshot().fiscalData().get("totalWithheld"));
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,withholdingMapper));
        assertEquals("comprobanteRetencion",xml.getDocumentElement().getTagName());assertEquals("2.0.0",xml.getDocumentElement().getAttribute("version"));
        assertEquals("02/2025",xmlText(xml,"periodoFiscal"));assertEquals("NO",xmlText(xml,"parteRel"));
        assertEquals("04",xmlText(xml,"tipoIdentificacionSujetoRetenido"));assertEquals(0,xml.getElementsByTagName("tipoSujetoRetenido").getLength());
        var sources=xml.getElementsByTagName("docSustento");assertEquals(2,sources.getLength());
        var first=(org.w3c.dom.Element)sources.item(0);var second=(org.w3c.dom.Element)sources.item(1);
        assertEquals("01",elementText(first,"codSustento"));assertEquals("02",elementText(second,"codSustento"));
        assertEquals("01",elementText(second,"codDocSustento"));assertEquals("001002000000321",elementText(first,"numDocSustento"));
        assertEquals("100.00",elementText(first,"totalSinImpuestos"));assertEquals("115.00",elementText(first,"importeTotal"));
        assertEquals("50.00",elementText(second,"totalSinImpuestos"));assertEquals("57.50",elementText(second,"importeTotal"));
        assertEquals(1,first.getElementsByTagName("impuestoDocSustento").getLength());
        assertEquals(2,first.getElementsByTagName("retencion").getLength());assertEquals(1,second.getElementsByTagName("retencion").getLength());
        assertEquals("15.00",elementText(first,"valorImpuesto"));assertEquals("7.50",elementText(second,"valorImpuesto"));
        assertEquals("1.80",first.getElementsByTagName("valorRetenido").item(0).getTextContent());
        assertEquals("6.30",first.getElementsByTagName("valorRetenido").item(1).getTextContent());
        assertEquals(1,first.getElementsByTagName("pago").getLength());assertEquals(1,second.getElementsByTagName("pago").getLength());
        assertEquals("115.00",elementText((org.w3c.dom.Element)first.getElementsByTagName("pago").item(0),"total"));
        assertEquals("57.50",elementText((org.w3c.dom.Element)second.getElementsByTagName("pago").item(0),"total"));
        assertEquals(accepted.identity().id(),postFiscalDocument(token,key,body,route).identity().id());
        runMappedDocument(accepted,withholdingMapper);assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(queried->authorizationReply(queried,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,authorizedArtifactCount(accepted));
        assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));assertEquals(1,sri.receptions.get());

        var foreign=postFiscalDocument(token,"foreign-id-withholding-"+UUID.randomUUID(),invoiceFixture("withholding-foreign-id.json"),route);
        var foreignXml=xmlDocument(VerifiedWireFixture.serialize(foreign,withholdingMapper));
        assertEquals("08",xmlText(foreignXml,"tipoIdentificacionSujetoRetenido"));assertEquals("02",xmlText(foreignXml,"tipoSujetoRetenido"));
        assertEquals("EXT000001",xmlText(foreignXml,"identificacionSujetoRetenido"));
        assertEquals(1,foreignXml.getElementsByTagName("docSustento").getLength());assertEquals("01",xmlText(foreignXml,"pagoLocExt"));
        runMappedDocument(foreign,withholdingMapper);assertEquals(RECEIVED,document(foreign).state());
        assertEquals(2,sri.receptions.get());assertEquals(2,countTenantDocuments());
    }

    @Test void invoiceUsesGeneralVatIn2026() throws Throwable {
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("invoice-mixed.json").put("issueDate","2026-02-07");
        var accepted=authorizeMapped(token,body,"invoices",invoiceMapper);
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,invoiceMapper));
        assertEquals("35.50",xmlText(xml,"importeTotal"));
    }

    @Test void incomeUsesEarlierEventAndKeepsVatBaseSeparate() throws Throwable {
        String route="/api/v1/withholding-certificates", token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("withholding-income.json");
        String rowPath="supportingDocuments[0].withholdings[0].";
        assertFiscalError(token,body,422,rowPath+"taxTypeCode",route);
        configureWithholding(Map.of("withholdingAgentCode","1"));
        var february=body.deepCopy().put("fiscalPeriod","2026-02");
        var febSource=(ObjectNode)february.at("/supportingDocuments/0");
        febSource.put("creditDate","2026-02-28");
        assertFiscalError(token,february,422,rowPath+"rate",route);
        ((ObjectNode)febSource.at("/withholdings/0")).put("rate",2).put("amount",2);
        var missing=body.deepCopy();
        ((ObjectNode)missing.at("/supportingDocuments/0")).remove(List.of("creditDate","paymentDate"));
        assertFiscalError(token,missing,422,"supportingDocuments[0].paymentDate",route);
        var conditional=body.deepCopy();
        ((ObjectNode)conditional.at("/supportingDocuments/0/withholdings/0")).put("withholdingCode","3481");
        assertFiscalError(token,conditional,422,rowPath+"withholdingCode",route);
        assertEquals(0,countTenantDocuments());
        assertEquals(0,countTenantJobs());
        var earlier=authorizeMapped(token,february,"withholding-certificates",withholdingMapper);
        assertEquals(new BigDecimal("6.50"),earlier.snapshot().fiscalData().get("totalWithheld"));
        var accepted=postFiscalDocument(token,"income-mar",body,route);
        assertEquals(new BigDecimal("7.50"),accepted.snapshot().fiscalData().get("totalWithheld"));
        assertEquals(accepted.identity().id(),postFiscalDocument(token,"income-mar",body,route).identity().id());
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,withholdingMapper));
        assertEquals("307",xmlText(xml,"codigoRetencion"));
        assertEquals("3.00",xmlText(xml,"valorRetenido"));
        runMappedDocument(accepted,withholdingMapper);
        assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,record));
        runLookup(accepted,DEFAULT_LOOKUP,5);
        assertEquals(AUTHORIZED,document(accepted).state());
    }

    @Test void isdUsesTransferAndDatedImportEligibility() throws Throwable {
        String route="/api/v1/withholding-certificates", token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("withholding-isd.json");
        String rowPath="supportingDocuments[0].withholdings[0].";
        assertFiscalError(token,body,422,rowPath+"taxTypeCode",route);
        configureWithholding(Map.of("isdWithholdingAgent",true));
        var wrongBase=body.deepCopy();
        ((ObjectNode)wrongBase.at("/supportingDocuments/0/withholdings/0/outflow")).put("exemptAmount",100);
        assertFiscalError(token,wrongBase,422,rowPath+"taxableBase",route);
        for(String heading:List.of("0000000000","9602001000","2520200000")) {
            var invalid=body.deepCopy();
            ((ObjectNode)invalid.at("/supportingDocuments/0/withholdings/0/outflow")).put("tariffSubheading",heading);
            assertFiscalError(token,invalid,422,rowPath+"outflow.tariffSubheading",route);
        }
        assertEquals(0,countTenantRows("billing.issuance_keys"));
        var reduced=authorizeMapped(token,body,"withholding-certificates",withholdingMapper);
        assertEquals(new BigDecimal("25.00"),reduced.snapshot().fiscalData().get("totalWithheld"));
        var xml=xmlDocument(VerifiedWireFixture.serialize(reduced,withholdingMapper));
        assertEquals("4586",xmlText(xml,"codigoRetencion")); assertEquals("331",xmlText(xml,"paisEfecPago"));
        assertEquals("NO",xmlText(xml,"pagExtSujRetNorLeg"));

        var general=body.deepCopy();
        var row=(ObjectNode)general.at("/supportingDocuments/0/withholdings/0");
        row.put("withholdingCode","4580").put("rate",5).put("taxableBase",900).put("amount",45);
        var out=(ObjectNode)row.get("outflow");
        out.put("operation","GENERAL_TRANSFER").put("exemptAmount",100).remove("tariffSubheading");
        var ordinary=authorizeMapped(token,general,"withholding-certificates",withholdingMapper);
        assertEquals(new BigDecimal("45.00"),ordinary.snapshot().fiscalData().get("totalWithheld"));
    }

    @Test void incomeTransportDividendAndTreatyUseDocumentedConditions() throws Throwable {
        String route="/api/v1/withholding-certificates", token=OidcTokens.token(tenant,"billing-writer","valid");
        configureWithholding(Map.of("withholdingAgentCode","1"));
        var body=invoiceFixture("withholding-income.json").put("issueDate","2026-08-10").put("fiscalPeriod","2026-08");
        var source=(ObjectNode)body.at("/supportingDocuments/0");
        source.put("paymentDate","2026-08-07").put("creditDate","2026-08-07");
        ((ArrayNode)source.get("withholdings")).remove(1);
        var row=(ObjectNode)source.at("/withholdings/0");
        String field="supportingDocuments[0].withholdings[0].";
        row.put("withholdingCode","310").put("rate",0).put("amount",0);
        assertFiscalError(token,body,422,field+"transportScenario",route);
        row.put("transportScenario","CUSTOMER_MEMBER_VEHICLE");
        var transport=authorizeMapped(token,body,"withholding-certificates",withholdingMapper);
        assertEquals(new BigDecimal("0.00"),transport.snapshot().fiscalData().get("totalWithheld"));

        row.remove("transportScenario"); row.put("withholdingCode","327").put("rate",12).put("amount",12)
                .put("ownershipDisclosureFailure",false);
        source.put("supportCode","10").put("typeCode","19");
        assertFiscalError(token,body,422,field+"dividend",route);
        row.putObject("dividend").put("corporateIncomeTax",17).put("profitYear","2025");
        var dividend=authorizeMapped(token,body,"withholding-certificates",withholdingMapper);
        assertEquals("2025",xmlText(xmlDocument(VerifiedWireFixture.serialize(dividend,withholdingMapper)),"ejerFisUtDiv"));

        source.put("supportCode","02").put("typeCode","15").put("paymentLocationCode","02");
        row.remove(List.of("dividend","ownershipDisclosureFailure"));
        row.put("withholdingCode","509").put("rate",8).put("amount",8);
        var foreign=source.putObject("foreignPayment").put("regimeCode","01").put("countryCode","331").put("treatyApplies",true)
                .put("preferentialRegime",false).put("residenceCertificate","Synthetic certificate").put("isdApplies",true)
                .put("beneficialOwner",true);
        var treaty=authorizeMapped(token,body,"withholding-certificates",withholdingMapper);
        var xml=xmlDocument(VerifiedWireFixture.serialize(treaty,withholdingMapper));
        assertEquals("SI",xmlText(xml,"aplicConvDobTrib")); assertEquals(0,xml.getElementsByTagName("pagExtSujRetNorLeg").getLength());
        foreign.put("countryCode","105");
        assertFiscalError(token,body,422,field+"withholdingCode",route);
    }

    @Test void certifiedBananaPurchaseChecksItsBaseAndSourceDate() throws Throwable {
        String token=OidcTokens.token(tenant,"billing-writer","valid"), route="/api/v1/withholding-certificates";
        var body=invoiceFixture("withholding-income.json");
        var source=(ObjectNode)body.at("/supportingDocuments/0");
        ((ArrayNode)source.get("withholdings")).remove(1);
        var row=(ObjectNode)source.at("/withholdings/0");
        row.put("withholdingCode","338").put("rate",1).put("amount",1);
        var banana=row.putObject("banana").put("boxes",10).put("unitPrice",10).put("minimumUnitPrice",8)
                .put("certificate","Synthetic agricultural certificate").put("validFrom","2026-03-01").put("validUntil","2026-12-31");
        String path="supportingDocuments[0].withholdings[0].";
        assertFiscalError(token,body,422,path+"banana.certificate",route);
        banana.put("validFrom","2026-02-01").put("boxes",11);
        assertFiscalError(token,body,422,path+"taxableBase",route);
        banana.put("boxes",10);
        var accepted=authorizeMapped(token,body,"withholding-certificates",withholdingMapper);
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,withholdingMapper));
        assertEquals("10",xmlText(xml,"numCajBan"));
        assertEquals("10.00",xmlText(xml,"precCajBan"));
    }

    private void configureWithholding(Map<String,Object> patch) throws Exception {
        given().auth().oauth2(OidcTokens.token(tenant,"billing-admin","valid")).contentType("application/json")
                .body(json.writeValueAsString(patch)).patch("/api/v1/issuers/"+issuer).then().statusCode(200);
    }

    @Test void withholdingRejectsUnknownRatesDuplicateSourcesAndUnsupportedConditionalProfiles()throws Throwable{
        String route="/api/v1/withholding-certificates",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("withholding-domestic.json");
        var unknown=body.deepCopy();((ObjectNode)unknown.path("supportingDocuments").get(0).path("withholdings").get(0)).put("withholdingCode","9999");
        assertFiscalError(token,unknown,422,"supportingDocuments[0].withholdings[0].withholdingCode",route);
        var amount=body.deepCopy();((ObjectNode)amount.path("supportingDocuments").get(0).path("withholdings").get(0)).put("amount",new BigDecimal("1.81"));
        assertFiscalError(token,amount,422,"supportingDocuments[0].withholdings[0].amount",route);
        var duplicate=body.deepCopy();((ObjectNode)duplicate.path("supportingDocuments").get(1)).put("number","001-002-000000321");
        assertFiscalError(token,duplicate,422,"supportingDocuments[1].number",route);
        var missing=body.deepCopy();((ObjectNode)missing.path("supportingDocuments").get(0)).remove("supportCode");
        assertFiscalError(token,missing,422,"supportingDocuments[0].supportCode",route);
        var unsupported=body.deepCopy();((ObjectNode)unsupported.path("supportingDocuments").get(0)).put("paymentLocationCode","02");
        assertFiscalError(token,unsupported,422,"supportingDocuments[0].paymentLocationCode",route);
        var dividend=body.deepCopy();((ObjectNode)dividend.path("supportingDocuments").get(0)).put("supportCode","10");
        assertFiscalError(token,dividend,422,"supportingDocuments[0].supportCode",route);
        var foreign=invoiceFixture("withholding-foreign-id.json");((ObjectNode)foreign.path("withheldParty")).remove("subjectTypeCode");
        assertFiscalError(token,foreign,422,"withheldParty.subjectTypeCode",route);
        var domestic=body.deepCopy();((ObjectNode)domestic.path("withheldParty")).put("subjectTypeCode","01");
        assertFiscalError(token,domestic,422,"withheldParty.subjectTypeCode",route);
        var total=body.deepCopy();((ObjectNode)total.path("supportingDocuments").get(0)).put("total",new BigDecimal("115.01"));
        assertFiscalError(token,total,422,"supportingDocuments[0].total",route);
        var base=body.deepCopy();((ObjectNode)base.path("supportingDocuments").get(0).path("withholdings").get(1))
                .put("taxableBase",new BigDecimal("10.00")).put("amount",new BigDecimal("7.00"));
        assertFiscalError(token,base,422,"supportingDocuments[0].withholdings",route);
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,countTenantRows("billing.issuance_keys"));
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.WITHHOLDING_CERTIFICATE,SriEnvironment.TEST))));
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
                .body("paths.'/api/v1/withholding-certificates'.post.requestBody.content.'application/json'.example.supportingDocuments[1].supportCode",equalTo("02"));
    }

    @Test void dispatchGuidePreservesDistinctRecipientsGoodsAndOptionalReferencesWithoutMoney()throws Throwable{
        String route="/api/v1/dispatch-guides",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("dispatch-guide.json");String key="guide-"+UUID.randomUUID();
        var accepted=postFiscalDocument(token,key,body,route);
        assertEquals(DocumentType.DISPATCH_GUIDE,accepted.identity().series().documentType());
        assertEquals("0804202606",accepted.identity().accessKey().substring(0,10));
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,guideMapper));
        assertEquals("guiaRemision",xml.getDocumentElement().getTagName());assertEquals("1.1.0",xml.getDocumentElement().getAttribute("version"));
        assertEquals("08/04/2026",xmlText(xml,"fechaIniTransporte"));assertEquals("09/04/2026",xmlText(xml,"fechaFinTransporte"));
        assertEquals("ABC1234",xmlText(xml,"placa"));assertEquals("0100000000003",xmlText(xml,"rucTransportista"));
        var destinations=xml.getElementsByTagName("destinatario");assertEquals(2,destinations.getLength());
        var first=(org.w3c.dom.Element)destinations.item(0);var second=(org.w3c.dom.Element)destinations.item(1);
        assertEquals("0100000000001",elementText(first,"identificacionDestinatario"));assertEquals("0100000000",elementText(second,"identificacionDestinatario"));
        assertEquals("Fixture destination A",elementText(first,"dirDestinatario"));assertEquals("Fixture destination B",elementText(second,"dirDestinatario"));
        assertEquals("SHIP-A",elementText(first,"codigoInterno"));assertEquals("2.50",elementText(first,"cantidad"));
        assertEquals("SHIP-B",elementText(second,"codigoInterno"));assertEquals("3.125",elementText(second,"cantidad"));
        assertEquals("0001",elementText(first,"codigoAdicional"));assertEquals("003",elementText(first,"codEstabDestino"));
        assertEquals("SYNTHETIC-001",elementText(first,"docAduaneroUnico"));assertEquals("Cuenca - Azogues",elementText(first,"ruta"));
        assertEquals("001-002-000000123",elementText(first,"numDocSustento"));
        assertEquals("1234567890",elementText(first,"numAutDocSustento"));assertEquals("02/04/2026",elementText(first,"fechaEmisionDocSustento"));
        assertEquals(0,second.getElementsByTagName("numAutDocSustento").getLength());assertEquals(0,second.getElementsByTagName("numDocSustento").getLength());
        for(String absent:List.of("tipoIdentificacionDestinatario","email","telefono","precioUnitario","impuestos","importeTotal","totalSinImpuestos","totalDescuento"))
            assertEquals(0,xml.getElementsByTagName(absent).getLength(),absent);
        var snapshotRecipients=(List<?>)accepted.snapshot().fiscalData().get("recipients");
        assertEquals("04",((Map<?,?>)snapshotRecipients.get(0)).get("identificationTypeCode"));
        assertEquals("05",((Map<?,?>)snapshotRecipients.get(1)).get("identificationTypeCode"));
        assertEquals("recipient@example.invalid",((Map<?,?>)snapshotRecipients.get(0)).get("email"));
        assertEquals(accepted.identity().id(),postFiscalDocument(token,key,body,route).identity().id());
        runMappedDocument(accepted,guideMapper);assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(queried->authorizationReply(queried,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        assertEquals(AUTHORIZED,document(accepted).state());assertEquals(1,authorizedArtifactCount(accepted));

        var without=postFiscalDocument(token,"guide-no-reference-"+UUID.randomUUID(),invoiceFixture("dispatch-guide-no-reference.json"),route);
        var noReference=xmlDocument(VerifiedWireFixture.serialize(without,guideMapper));
        assertEquals(2,noReference.getElementsByTagName("destinatario").getLength());assertEquals(0,noReference.getElementsByTagName("codDocSustento").getLength());
        assertEquals(0,noReference.getElementsByTagName("numDocSustento").getLength());assertEquals(0,noReference.getElementsByTagName("importeTotal").getLength());
        runMappedDocument(without,guideMapper);assertEquals(RECEIVED,document(without).state());
        assertEquals("000000002",without.identity().sequence());assertEquals(2,sri.receptions.get());assertEquals(2,countTenantDocuments());
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
    }

    @Test void invalidGuideDatesIdentificationAndItemsNeverQueue()throws Throwable{
        String route="/api/v1/dispatch-guides",token=OidcTokens.token(tenant,"billing-writer","valid");
        var body=invoiceFixture("dispatch-guide.json");
        var end=body.deepCopy();end.put("transportEndDate","2026-04-07");assertFiscalError(token,end,422,"transportEndDate",route);
        var start=body.deepCopy();start.put("transportStartDate","2026-04-09");assertFiscalError(token,start,422,"transportStartDate",route);
        var wrongId=body.deepCopy();((ObjectNode)wrongId.path("recipients").get(0)).put("identificationNumber","0100000000");
        assertFiscalError(token,wrongId,422,"recipients[0].identificationNumber",route);
        var empty=body.deepCopy();((ObjectNode)empty.path("recipients").get(1)).putArray("items");
        assertFiscalError(token,empty,422,"recipients[1].items",route);
        var quantity=body.deepCopy();((ObjectNode)quantity.path("recipients").get(0).path("items").get(0)).put("quantity",0);
        assertFiscalError(token,quantity,422,"recipients[0].items[0].quantity",route);
        var money=body.deepCopy();((ObjectNode)money.path("recipients").get(0).path("items").get(0)).put("unitPrice",10);
        assertFiscalError(token,money,422,"recipients[0].items[0].unitPrice",route);
        var ref=body.deepCopy();((ObjectNode)ref.path("recipients").get(0).path("supportingDocument")).put("authorizationNumber","0".repeat(49));
        assertFiscalError(token,ref,422,"recipients[0].supportingDocument.authorizationNumber",route);
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,countTenantRows("billing.issuance_keys"));
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.DISPATCH_GUIDE,SriEnvironment.TEST))));
        given().accept("application/json").get("/q/openapi").then().statusCode(200)
                .body("paths.'/api/v1/dispatch-guides'.post.requestBody.content.'application/json'.example.recipients[1].identificationTypeCode",equalTo("05"));
    }

    @Test void issuedLocationAndArtifactQueriesNeverContactSriAgain()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        var payload=invoiceFixture("invoice-zero.json");
        var response=given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key","query-"+UUID.randomUUID())
                .body(json.writeValueAsString(payload)).post("/api/v1/invoices").then().statusCode(202).extract().response();
        String location=response.getHeader("Location"),id=response.jsonPath().getString("id");
        var accepted=VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,UUID.fromString(id))).orElseThrow();
        assertEquals("/api/v1/documents/"+id,URI.create(location).getPath(),"Acceptance Location path.");
        runMappedDocument(accepted,invoiceMapper);assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(queried->authorizationReply(queried,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        var authorized=document(accepted);assertEquals(AUTHORIZED,authorized.state());
        byte[] signed=artifact(accepted,SIGNED_XML),wrapper=artifact(accepted,AUTHORIZED_XML);
        assertFalse(Arrays.equals(signed,wrapper));
        int receptions=sri.receptions.get(),lookups=sri.lookups.get();
        QuarkusMock.installMockForType(sri.gateway,SriGateway.class);
        String reader=OidcTokens.token(tenant,"billing-reader","valid"),otherReader=OidcTokens.token(other,"billing-reader","valid");
        for(int i=0;i<3;i++){
            var fetched=given().auth().oauth2(reader).get(location);
            assertEquals(200,fetched.statusCode(),"The actual issuance Location must resolve.");
            fetched.then().body("id",equalTo(id),"status",equalTo("AUTHORIZED"),"accessKey",equalTo(accepted.identity().accessKey()))
                    .body("availableArtifacts",org.hamcrest.Matchers.hasItems("unsigned-xml","signed-xml","authorized-xml"));
            given().auth().oauth2(reader).queryParam("accessKey",accepted.identity().accessKey()).get("/api/v1/documents")
                    .then().statusCode(200).body("items.size()",equalTo(1)).body("items[0].id",equalTo(id));
            assertArrayEquals(signed,given().auth().oauth2(reader).get(location+"/artifacts/signed-xml").then().statusCode(200).extract().asByteArray());
            assertArrayEquals(wrapper,given().auth().oauth2(reader).get(location+"/artifacts/authorized-xml").then().statusCode(200).extract().asByteArray());
        }
        given().auth().oauth2(otherReader).get(location).then().statusCode(404);
        given().auth().oauth2(otherReader).get(location+"/artifacts/authorized-xml").then().statusCode(404);
        given().auth().oauth2(otherReader).queryParam("accessKey",accepted.identity().accessKey()).get("/api/v1/documents")
                .then().statusCode(200).body("items.size()",equalTo(0));
        assertEquals(receptions,sri.receptions.get());assertEquals(lookups,sri.lookups.get());
        assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));assertEquals(1,countJobs(accepted.identity().id(),AUTHORIZATION_LOOKUP));
    }

    @Test void localCancellationRetiresQueuedWorkAndReplaysOriginalHistoryAndNumber()throws Throwable{
        String writer=OidcTokens.token(tenant,"billing-writer","valid"),admin=OidcTokens.token(tenant,"billing-admin","valid");
        var body=invoiceFixture("invoice-zero.json");String key="cancel-"+UUID.randomUUID();
        var accepted=postInvoice(writer,key,body);String route="/api/v1/documents/"+accepted.identity().id()+"/cancel";
        String reason="Duplicate entry discovered before submission";
        given().auth().oauth2(writer).contentType("application/json").body("{").post(route).then().statusCode(400);
        given().auth().oauth2(writer).contentType("application/json").body(Map.of("reason"," ")).post(route)
                .then().statusCode(422).body("errors[0].field",equalTo("reason"));
        given().auth().oauth2(writer).contentType("application/json").body(Map.of("reason","x".repeat(251))).post(route)
                .then().statusCode(422);
        given().auth().oauth2(OidcTokens.token(tenant,"billing-reader","valid")).contentType("application/json")
                .body(Map.of("reason",reason)).post(route).then().statusCode(403);
        given().auth().oauth2(OidcTokens.token(other,"billing-writer","valid")).contentType("application/json")
                .body(Map.of("reason",reason)).post(route).then().statusCode(404);
        given().auth().oauth2(writer).contentType("application/json").body(Map.of("reason",reason))
                .post("/api/v1/documents/"+UUID.randomUUID()+"/cancel").then().statusCode(404);
        assertEquals(QUEUED,document(accepted).state());assertEquals(JobStatus.QUEUED,issuanceJob(accepted).status());
        // Existing local bytes, if any, are immutable and retained on cancellation.
        byte[] prior="<synthetic>existing unsigned bytes</synthetic>".getBytes(StandardCharsets.UTF_8);
        VertxContextSupport.subscribeAndAwait(()->artifacts.storeOnce(tenant,accepted.identity().id(),UNSIGNED_XML,prior));
        var first=given().auth().oauth2(writer).contentType("application/json").body(Map.of("reason","  "+reason+"  "))
                .post(route).then().statusCode(200).body("id",equalTo(accepted.identity().id().toString()),"status",equalTo("CANCELLED"))
                .extract().jsonPath();
        Instant at=Instant.parse(first.getString("cancelledAt"));
        given().auth().oauth2(admin).contentType("application/json").body(Map.of("reason","Different request reason"))
                .post(route).then().statusCode(200).body("cancelledAt",equalTo(first.getString("cancelledAt")));
        var replay=VertxContextSupport.subscribeAndAwait(()->cancellation.cancel(
                new CallerContext(tenant,"second-actor",Set.of("billing-admin")),accepted.identity().id(),"Different actor"));
        assertEquals(at,replay.cancelledAt());
        var history=VertxContextSupport.subscribeAndAwait(()->documents.history(tenant,accepted.identity().id()));
        assertEquals(2,history.size());assertEquals(CANCELLED,history.getLast().current());assertEquals("local-fixture-user",history.getLast().actor());
        assertEquals(reason,history.getLast().localReason());assertEquals("local-cancellation",history.getLast().source());assertEquals(at,history.getLast().occurredAt());
        given().auth().oauth2(writer).get("/api/v1/documents/"+accepted.identity().id()).then().statusCode(200)
                .body("status",equalTo("CANCELLED"),"cancellation.reason",equalTo(reason),"cancellation.actor",equalTo("local-fixture-user"),
                        "cancellation.cancelledAt",equalTo(first.getString("cancelledAt")));
        var job=issuanceJob(accepted);assertEquals(JobStatus.CANCELLED,job.status());assertEquals(0,job.attemptCount());assertNull(job.claimToken());
        assertFalse(metadata(accepted).receptionMayHaveStarted());assertArrayEquals(prior,artifact(accepted,UNSIGNED_XML));
        run();assertEquals(0,sri.receptions.get());assertEquals(0,sri.lookups.get());
        var same=postInvoice(writer,key,body);assertEquals(accepted.identity().id(),same.identity().id());assertEquals(CANCELLED,same.state());
        assertEquals(accepted.identity().accessKey(),same.identity().accessKey());assertEquals(1,countJobs(accepted.identity().id(),ISSUANCE));
        var second=postInvoice(writer,"new-after-cancel-"+UUID.randomUUID(),body);
        assertEquals("000000002",second.identity().sequence());assertNotEquals(accepted.identity().accessKey(),second.identity().accessKey());
        VertxContextSupport.subscribeAndAwait(()->cancellation.cancel(caller,second.identity().id(),"Dispose local fixture"));
        run();assertEquals(0,sri.receptions.get());assertEquals(2,countTenantDocuments());
    }

    @Test void controlledCancellationAndClaimTransactionsHaveExactlyOneWinner()throws Throwable{
        String writer=OidcTokens.token(tenant,"billing-writer","valid");var body=invoiceFixture("invoice-zero.json");
        var first=postInvoice(writer,"cancel-wins-"+UUID.randomUUID(),body);
        var cancelledReady=new CountDownLatch(1);var releaseCancel=new CompletableFuture<Void>();
        try(var executor=Executors.newFixedThreadPool(2)){
            var cancelling=executor.submit(()->awaitOnThread(()->tx.inTransaction(()->cancellation.cancel(caller,first.identity().id(),"Cancellation wins")
                    .chain(result->holdOnContext(result,cancelledReady,releaseCancel)))));
            try{
                assertTrue(cancelledReady.await(10,TimeUnit.SECONDS));
                // Cancellation has updated job and document but is holding the
                // transaction open. SKIP LOCKED cannot claim the still-visible old queue row.
                var claimed=VertxContextSupport.subscribeAndAwait(()->jobs.claimDue(Set.of(ISSUANCE),clock.instant(),LEASE,100));
                assertTrue(claimed.stream().noneMatch(job->job.documentId().equals(first.identity().id())));
                assertTrue(claimed.isEmpty());
            }finally{releaseCancel.complete(null);}
            assertEquals(CANCELLED,cancelling.get(15,TimeUnit.SECONDS).status());
        }
        assertEquals(JobStatus.CANCELLED,issuanceJob(first).status());assertEquals(CANCELLED,document(first).state());
        assertEquals(0,sri.receptions.get());

        var second=postInvoice(writer,"claim-wins-"+UUID.randomUUID(),body);
        var claimReady=new CountDownLatch(1);var releaseClaim=new CompletableFuture<Void>();
        try(var executor=Executors.newFixedThreadPool(2)){
            var claiming=executor.submit(()->awaitOnThread(()->tx.inTransaction(()->jobs.claimDue(Set.of(ISSUANCE),clock.instant(),LEASE,1)
                    .chain(claimed->holdOnContext(claimed,claimReady,releaseClaim)))));
            java.util.concurrent.Future<io.restassured.response.Response> losing=null;
            try{
                assertTrue(claimReady.await(10,TimeUnit.SECONDS));
                var requestStarted=new CountDownLatch(1);
                losing=executor.submit(()->{requestStarted.countDown();return given().auth().oauth2(writer).contentType("application/json")
                        .body(Map.of("reason","Late cancellation")).post("/api/v1/documents/"+second.identity().id()+"/cancel");});
                assertTrue(requestStarted.await(5,TimeUnit.SECONDS));
                final var waiting=losing;
                assertThrows(TimeoutException.class,()->waiting.get(250,TimeUnit.MILLISECONDS));
            }finally{releaseClaim.complete(null);}
            var claim=claiming.get(15,TimeUnit.SECONDS).getFirst();assertEquals(second.identity().id(),claim.documentId());
            losing.get(15,TimeUnit.SECONDS).then().statusCode(409).body("code",equalTo("DOCUMENT_NOT_CANCELLABLE"));
            assertEquals(PROCESSING,document(second).state());assertEquals(JobStatus.CLAIMED,issuanceJob(second).status());
            assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(()->worker.handle(claim)));
            assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(claim,clock.instant())));
        }
        assertEquals(RECEIVED,document(second).state());assertEquals(1,sri.receptions.get());
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->documents.history(tenant,second.identity().id()))
                .stream().filter(event->event.current()==CANCELLED).count());
    }

    @Test void localCancellationCannotRewriteReceivedAuthorizedRejectedOrUncertainReview()throws Throwable{
        String writer=OidcTokens.token(tenant,"billing-writer","valid");
        var received=receivedDocument();assertNotCancellable(writer,received);
        String record=authorizationRecord("AUTORIZADO",received,artifact(received,SIGNED_XML));
        sri.lookupResponse.set(queried->authorizationReply(queried,record));runLookup(received,DEFAULT_LOOKUP,5);
        assertEquals(AUTHORIZED,document(received).state());assertNotCancellable(writer,received);
        byte[] wrapper=artifact(received,AUTHORIZED_XML);

        sri.mode.set(LoopbackSri.Mode.RETURNED);
        var rejected=acceptNew();run();assertEquals(REJECTED,document(rejected).state());assertNotCancellable(writer,rejected);
        var diagnostics=document(rejected).sriMessages();

        sri.mode.set(LoopbackSri.Mode.CLOSE_AFTER_REQUEST);
        var ambiguous=acceptNew();run();assertEquals(PROCESSING,document(ambiguous).state());
        assertTrue(metadata(ambiguous).receptionMayHaveStarted());assertNotCancellable(writer,ambiguous);
        sri.lookupResponse.set(queried->authorizationReply(queried));
        runLookup(ambiguous,new LookupPolicy(1,Duration.ofHours(1),Duration.ofSeconds(2),Duration.ofSeconds(2)),5);
        assertEquals(REVIEW_REQUIRED,document(ambiguous).state());assertNotCancellable(writer,ambiguous);
        assertEquals(1,countJobs(ambiguous.identity().id(),AUTHORIZATION_LOOKUP));
        assertArrayEquals(wrapper,artifact(received,AUTHORIZED_XML));assertEquals(AUTHORIZED,document(received).state());
        assertEquals(diagnostics,document(rejected).sriMessages());assertEquals(REJECTED,document(rejected).state());
        assertEquals(REVIEW_REQUIRED,document(ambiguous).state());assertEquals(3,sri.receptions.get());assertEquals(2,sri.lookups.get());
    }

    private void assertNotCancellable(String token,FiscalDocument doc){
        given().auth().oauth2(token).contentType("application/json").body(Map.of("reason","Too late"))
                .post("/api/v1/documents/"+doc.identity().id()+"/cancel").then().statusCode(409).body("code",equalTo("DOCUMENT_NOT_CANCELLABLE"));
    }
    private static <R> Uni<R> holdOnContext(R value,CountDownLatch ready,CompletableFuture<Void> release){
        var context=Vertx.currentContext();
        return Uni.createFrom().emitter(emitter->{
            ready.countDown();
            release.whenComplete((ignored,failure)->context.runOnContext(event->{
                if(failure==null)emitter.complete(value);else emitter.fail(failure);
            }));
        });
    }
    private static <R> R awaitOnThread(java.util.function.Supplier<Uni<R>> operation)throws Exception{
        try{return VertxContextSupport.subscribeAndAwait(operation);}
        catch(Throwable failure){throw failure instanceof Exception exception?exception:new RuntimeException(failure);}
    }

    @Test void authorizedRidesRenderFiveRealTypedFixturesAndDecodeAccessKey()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        record Example(String route,String fixture,FiscalWireMapper mapper,String title,List<String> fields){}
        var examples=List.of(
                new Example("invoices","invoice-mixed.json",invoiceMapper,"FACTURA",
                        List.of("Synthetic Buyer","BOOK-01","35.50","Payment allocations","Synthetic & test")),
                new Example("credit-notes","credit-note-zero.json",creditMapper,"NOTA DE CRÉDITO",
                        List.of("001-002-000000123","Return of one damaged unit","RETURN-01","19.00")),
                new Example("debit-notes","debit-note-zero.json",debitMapper,"NOTA DE DÉBITO",
                        List.of("001-002-000000123","Charge adjustment A","12.30","2.20")),
                new Example("withholding-certificates","withholding-domestic.json",withholdingMapper,"COMPROBANTE DE RETENCIÓN",
                        List.of("Synthetic Supplier","02/2025","001-002-000000321","6.30","15.60")),
                new Example("dispatch-guides","dispatch-guide.json",guideMapper,"GUÍA DE REMISIÓN",
                        List.of("ABC1234","Fixture destination A","Fixture destination B","Delivery of goods","2.5","3.125")));
        for(var example:examples){
            var doc=authorizeMapped(token,invoiceFixture(example.fixture()),example.route(),example.mapper());
            assertEquals(1,countJobs(doc.identity().id(),RIDE_RENDER));
            given().auth().oauth2(token).get(rideUrl(doc)).then().statusCode(404);
            var before=doc;int receptions=sri.receptions.get(),lookups=sri.lookups.get();
            runRide(doc,rideRenderer);
            assertEquals(JobStatus.COMPLETED,rideJob(doc).status());
            assertEquals(before,document(doc));
            assertEquals(receptions,sri.receptions.get());assertEquals(lookups,sri.lookups.get());
            var bytes=given().auth().oauth2(token).get(rideUrl(doc)).then().statusCode(200)
                    .contentType("application/pdf").extract().asByteArray();
            assertArrayEquals(artifact(doc,RIDE_PDF),bytes);
            assertEquals(1,artifactCount(doc,RIDE_PDF));
            try(var pdf=Loader.loadPDF(bytes)){
                String extracted=new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");
                for(String expected:List.of(example.title(),doc.identity().accessKey(),"001-002-000000001",
                        "2025-02-07T14:30:00-05:00","PRUEBAS (TEST)",taxId))
                    assertTrue(extracted.contains(expected),()->example.route()+" missing "+expected+": "+extracted);
                for(String expected:example.fields())assertTrue(extracted.contains(expected),()->example.route()+" missing "+expected+": "+extracted);
                if(example.route().equals("dispatch-guides")){
                    assertFalse(extracted.contains("USD"));assertFalse(extracted.contains("Total (Importe total)"));
                    assertFalse(extracted.contains("Tax groups"));
                }
                if(example.route().equals("invoices")){
                    var page=new PDFRenderer(pdf).renderImageWithDPI(0,200);
                    int w=page.getWidth(),h=page.getHeight()/2;
                    var source=new RGBLuminanceSource(w,h,page.getRGB(0,0,w,h,null,0,w));
                    var result=new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(source)),
                            Map.of(DecodeHintType.POSSIBLE_FORMATS,List.of(BarcodeFormat.CODE_128),DecodeHintType.TRY_HARDER,true));
                    assertEquals(doc.identity().accessKey(),result.getText());
                }
            }
        }
        assertEquals(5,sri.receptions.get());assertEquals(5,sri.lookups.get());
    }

    @Test void longInvoicePaginatesAndUsesHistoricalIssuerAndEscapedAccentedValues()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        var input=invoiceFixture("invoice-zero.json");
        ((ObjectNode)input.get("buyer")).put("legalName","María José Álvarez");
        var lines=input.putArray("lines");
        for(int i=1;i<=90;i++){
            var line=lines.addObject();
            line.put("productCode",String.format(Locale.ROOT,"LONG-%03d",i));
            line.put("description","Synthetic line "+i+(i==90?" & <last>":""));
            line.put("quantity",1);line.put("unitPrice",10);line.put("discount",0);
            var tax=line.putArray("taxes").addObject();
            tax.put("taxCode","2");tax.put("rateCode","0");tax.put("rate",0);tax.put("taxableBase",10);tax.put("amount",0);
        }
        ((ObjectNode)input.get("payments").get(0)).put("amount",900);
        var authorized=authorizeMapped(token,input,"invoices",invoiceMapper);
        VertxContextSupport.subscribeAndAwait(()->issuers.update(tenant,issuer,i->new Issuer(i.id(),i.tenantId(),i.taxId(),
                "Changed issuer",i.tradeName(),"Changed address",i.accountingRequired(),i.specialTaxpayerNumber(),i.withholdingAgentCode(),
                i.rimpeTaxpayer(),i.environment(),i.status(),i.createdAt(),Instant.now())));
        runRide(authorized,rideRenderer);
        assertEquals(JobStatus.COMPLETED,rideJob(authorized).status());
        try(var pdf=Loader.loadPDF(artifact(authorized,RIDE_PDF))){
            assertTrue(pdf.getNumberOfPages()>1);
            String text=new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");
            assertTrue(text.contains("María José Álvarez"));assertTrue(text.contains("LONG-090"));
            assertTrue(text.contains("Synthetic line 90 & <last>"));assertTrue(text.contains("900.00"));
            assertTrue(text.contains("Synthetic issuer"));assertFalse(text.contains("Changed issuer"));
        }
    }

    @Test void rideFailureRetriesOnlyRenderingAndConcurrentCompletionsReuseFirstPdf()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        var doc=authorizeMapped(token,invoiceFixture("invoice-zero.json"),"invoices",invoiceMapper);
        byte[] signed=artifact(doc,SIGNED_XML),wrapper=artifact(doc,AUTHORIZED_XML);
        var calls=new AtomicInteger();
        given().auth().oauth2(token).get(rideUrl(doc)).then().statusCode(404);
        runRide(doc,(document,authorization,receipt)->{
            calls.incrementAndGet();return Uni.createFrom().failure(new RideRenderFailure(RideRenderFailure.Kind.RENDER_FAILED));
        });
        var retry=rideJob(doc);assertEquals(JobStatus.QUEUED,retry.status());assertEquals(1,retry.failureCount());
        assertEquals(clock.instant().plusSeconds(5),retry.dueAt());
        assertEquals(doc,document(doc));assertEquals(0,artifactCount(doc,RIDE_PDF));
        given().auth().oauth2(token).get(rideUrl(doc)).then().statusCode(404);
        clock.advance(Duration.ofSeconds(5));
        var claim=claimRide(doc);
        var ready=new CountDownLatch(2);var releaseFirst=new CompletableFuture<Void>();var releaseSecond=new CompletableFuture<Void>();
        var original=new AtomicReference<byte[]>();var competitor=new AtomicReference<byte[]>();
        RideRenderer first=(document,authorization,receipt)->rideRenderer.render(document,authorization,receipt)
                .chain(bytes->{calls.incrementAndGet();original.set(bytes);return holdOnContext(bytes,ready,releaseFirst);});
        RideRenderer second=(document,authorization,receipt)->rideRenderer.render(document,authorization,receipt)
                .chain(bytes->{calls.incrementAndGet();byte[] different=Arrays.copyOf(bytes,bytes.length+1);different[different.length-1]=10;
                    competitor.set(different);return holdOnContext(different,ready,releaseSecond);});
        try(var executor=Executors.newFixedThreadPool(2)){
            var a=executor.submit(()->awaitOnThread(()->rideWorker(first).handle(claim)));
            var b=executor.submit(()->awaitOnThread(()->rideWorker(second).handle(claim)));
            try{
                assertTrue(ready.await(40,TimeUnit.SECONDS),"Both independent renders must reach the completion gate.");
                assertFalse(Arrays.equals(original.get(),competitor.get()));
                releaseFirst.complete(null);
                assertInstanceOf(JobHandler.Completed.class,a.get(30,TimeUnit.SECONDS));
                assertArrayEquals(original.get(),artifact(doc,RIDE_PDF));
                releaseSecond.complete(null);
                assertInstanceOf(JobHandler.Completed.class,b.get(30,TimeUnit.SECONDS));
                assertArrayEquals(original.get(),artifact(doc,RIDE_PDF));
            }finally{releaseFirst.complete(null);releaseSecond.complete(null);}
        }
        assertEquals(3,calls.get());
        // Simulated worker death after the first PDF commit but before job completion.
        clock.advance(Duration.ofSeconds(61));
        var recovered=claimRide(doc);
        assertNotEquals(claim.claimToken(),recovered.claimToken());
        assertInstanceOf(JobHandler.Completed.class,VertxContextSupport.subscribeAndAwait(()->rideWorker((d,a,signedXml)->{
            fail("Stored RIDE must be reused before rendering.");return Uni.createFrom().nullItem();
        }).handle(recovered)));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(recovered,clock.instant())));
        assertEquals(JobStatus.COMPLETED,rideJob(doc).status());assertEquals(1,artifactCount(doc,RIDE_PDF));
        assertEquals(1,sri.receptions.get());assertEquals(1,sri.lookups.get());assertEquals(doc,document(doc));
        assertArrayEquals(signed,artifact(doc,SIGNED_XML));assertArrayEquals(wrapper,artifact(doc,AUTHORIZED_XML));
        byte[] a=given().auth().oauth2(token).get(rideUrl(doc)).then().statusCode(200).contentType("application/pdf").extract().asByteArray();
        byte[] b=given().auth().oauth2(token).get(rideUrl(doc)).then().statusCode(200).extract().asByteArray();
        assertArrayEquals(original.get(),a);assertArrayEquals(a,b);
        given().auth().oauth2(OidcTokens.token(other,"billing-reader","valid")).get(rideUrl(doc)).then().statusCode(404);
    }

    @Test void rideRejectsMismatchedAuthorizedEvidenceWithoutChangingDocument()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        var doc=authorizeMapped(token,invoiceFixture("invoice-zero.json"),"invoices",invoiceMapper);
        var signed=artifact(doc,SIGNED_XML);
        var wrapper=artifact(doc,AUTHORIZED_XML);
        var wrong=new String(wrapper,StandardCharsets.UTF_8).replace("Printed book","Different item")
                .getBytes(StandardCharsets.UTF_8);
        assertFalse(Arrays.equals(wrapper,wrong));
        var error=assertThrows(RideRenderFailure.class,()->VertxContextSupport.subscribeAndAwait(()->rideRenderer.render(doc,wrong,signed)));
        assertEquals(RideRenderFailure.Kind.INVALID_EVIDENCE,error.kind());
        assertEquals(doc,document(doc));assertEquals(0,artifactCount(doc,RIDE_PDF));
        assertEquals(1,sri.receptions.get());assertEquals(1,sri.lookups.get());
    }

    @Test void timeoutMetricsAndWorkerLogsKeepInboundCorrelationWithoutFiscalPayload()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        String admin=OidcTokens.token(tenant,"billing-admin","valid");
        var input=invoiceFixture("invoice-zero.json");
        ((ObjectNode)input.get("buyer")).put("legalName","OPS-REDACTION-SENTINEL");
        String key="ops-"+UUID.randomUUID();UUID correlation=UUID.randomUUID();
        var response=given().auth().oauth2(token).contentType("application/json").header("X-Correlation-Id",correlation.toString())
                .header("Idempotency-Key",key).body(json.writeValueAsString(input)).post("/api/v1/invoices").then().statusCode(202)
                .header("X-Correlation-Id",equalTo(correlation.toString())).extract().response();
        UUID id=UUID.fromString(response.jsonPath().getString("id"));
        var accepted=VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,id)).orElseThrow();
        var job=issuanceJob(accepted);assertEquals(correlation,job.correlationId());
        given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key",key)
                .body(json.writeValueAsString(input)).post("/api/v1/invoices").then().statusCode(202).body("id",equalTo(id.toString()));
        given().auth().oauth2(admin).queryParam("resourceId",id).queryParam("action","DOCUMENT_TRANSITION")
                .get("/api/v1/audit-events").then().statusCode(200).body("items.size()",equalTo(1)).body("items[0].newStatus",equalTo("QUEUED"))
                .body("items[0].correlationId",equalTo(correlation.toString()));
        if(clock.instant().isBefore(accepted.acceptedAt()))clock.advance(Duration.between(clock.instant(),accepted.acceptedAt()).plusSeconds(1));
        var counter=metrics.counter("billing.sri.outcomes","operation","reception","outcome","read_timeout");
        var timer=metrics.timer("billing.sri.duration","operation","reception","outcome","read_timeout");
        var completed=metrics.counter("billing.job.attempts","job_kind","issuance","outcome","completed");
        double before=counter.count(),beforeJobs=completed.count();long beforeTimer=timer.count();
        var messages=new CopyOnWriteArrayList<String>();
        var logger=java.util.logging.Logger.getLogger("billing.operations");
        var capture=new java.util.logging.Handler(){
            @Override public void publish(java.util.logging.LogRecord record){
                String message=record instanceof org.jboss.logmanager.ExtLogRecord extended?extended.getFormattedMessage():record.getMessage();
                messages.add(message);
            }
            @Override public void flush(){}
            @Override public void close(){}
        };
        logger.addHandler(capture);
        var receive=URI.create("http://127.0.0.1:"+sri.server.getAddress().getPort()+"/receive");
        var lookup=URI.create("http://127.0.0.1:"+sri.server.getAddress().getPort()+"/lookup");
        sri.mode.set(LoopbackSri.Mode.READ_TIMEOUT);
        try(var gateway=new SriSoapGateway(receive,receive,lookup,lookup,Duration.ofSeconds(1),Duration.ofMillis(200),
                Duration.ofSeconds(1),Duration.ofMillis(200),1024*1024,telemetry)){
            var measured=new JobRunner(jobs,clock,1,LEASE,5,Duration.ofSeconds(5),Duration.ofMinutes(5),telemetry,correlations);
            runMappedDocument(accepted,invoiceMapper,gateway,measured);
        }finally{logger.removeHandler(capture);}
        assertEquals(1,sri.receptions.get());
        assertTrue(new String(sri.lastReceipt(),StandardCharsets.UTF_8).contains("OPS-REDACTION-SENTINEL"));
        assertEquals(before+1,counter.count());assertEquals(beforeTimer+1,timer.count());assertEquals(beforeJobs+1,completed.count());
        assertEquals(PROCESSING,document(accepted).state());assertEquals(1,countJobs(id,AUTHORIZATION_LOOKUP));
        String logs=String.join("\n",messages);
        for(String name:List.of("JOB_ATTEMPT","SRI_OUTCOME","JOB_OUTCOME")){
            assertTrue(messages.stream().anyMatch(message->message.contains(name)&&message.contains(correlation.toString())&&message.contains(job.id().toString())),
                    ()->"Missing correlated "+name+": "+logs);
        }
        for(String value:List.of("OPS-REDACTION-SENTINEL",accepted.identity().accessKey(),receive.toString(),token))
            assertFalse(logs.contains(value));
        given().auth().oauth2(admin).queryParam("resourceId",id).queryParam("action","DOCUMENT_TRANSITION")
                .get("/api/v1/audit-events").then().statusCode(200).body("items.size()",equalTo(2))
                .body("items[0].previousStatus",equalTo("QUEUED")).body("items[0].newStatus",equalTo("PROCESSING"))
                .body("items[0].correlationId",equalTo(correlation.toString()));
        VertxContextSupport.subscribeAndAwait(queueSampler::refresh);
        int management=ConfigProvider.getConfig().getValue("quarkus.management.test-port",Integer.class);
        given().baseUri("http://127.0.0.1").port(management).get("/q/health/ready").then().statusCode(200).body("status",equalTo("UP"));
        String export=given().baseUri("http://127.0.0.1").port(management).get("/q/metrics").then().statusCode(200).extract().asString();
        for(String series:List.of("billing_sri_outcomes_total","billing_sri_duration_seconds_count","billing_job_attempts_total","billing_jobs_waiting","billing_queue_sample_available"))
            assertTrue(export.contains(series),()->"Missing metric "+series);
        assertTrue(metrics.get("billing.jobs.waiting").tag("job_kind","authorization_lookup").gauge().value()>=1);
        assertFalse(export.contains("OPS-REDACTION-SENTINEL"));assertFalse(export.contains(job.id().toString()));
        assertFalse(export.contains(accepted.identity().accessKey()));assertFalse(export.contains(receive.toString()));
        given().get("/q/health/ready").then().statusCode(404);
    }

    @Test void rideRetainsOfficialAnnex26ProviderValueFromAuthorizedRecord()throws Throwable{
        String provider="0190000000001",token=OidcTokens.token(tenant,"billing-writer","valid");
        var accepted=postInvoice(token,"provider-ride-"+UUID.randomUUID(),invoiceFixture("invoice-zero.json"));
        runMappedDocument(accepted,invoiceMapper,provider);assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        var doc=document(accepted);assertEquals(AUTHORIZED,doc.state());runRide(doc,rideRenderer);
        assertEquals(JobStatus.COMPLETED,rideJob(doc).status());
        try(var pdf=Loader.loadPDF(artifact(doc,RIDE_PDF))){
            String text=new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");
            assertTrue(text.contains("RUC Proveedor"));assertTrue(text.contains(provider));
            assertFalse(text.contains("RUCProveedorSistema"));
        }
        var signed=xmlDocument(artifact(doc,SIGNED_XML));
        var fields=signed.getElementsByTagName("campoAdicional");int count=0;
        for(int i=0;i<fields.getLength();i++){
            var field=(org.w3c.dom.Element)fields.item(i);
            if("RUC Proveedor".equals(field.getAttribute("nombre"))){assertEquals(provider,field.getTextContent());count++;}
        }
        assertEquals(1,count);assertEquals(1,sri.receptions.get());assertEquals(1,sri.lookups.get());
    }

    @Test void purchaseSettlementUsesSupplierSpecificType03SnapshotAndAuthorizedPdf()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid"),route="/api/v1/purchase-settlements";
        String key="purchase-"+UUID.randomUUID();var input=invoiceFixture("purchase-settlement.json");
        var accepted=postFiscalDocument(token,key,input,route);var identity=accepted.identity();
        assertEquals(DocumentType.PURCHASE_SETTLEMENT,identity.series().documentType());
        assertEquals("03",identity.accessKey().substring(8,10));assertEquals("000000001",identity.sequence());
        assertEquals("1.1.0",identity.schemaVersion());
        assertEquals(new BigDecimal("57.50"),accepted.snapshot().fiscalData().get("total"));
        var xml=xmlDocument(VerifiedWireFixture.serialize(accepted,purchaseMapper));
        assertEquals("liquidacionCompra",xml.getDocumentElement().getTagName());
        assertEquals("1.1.0",xml.getDocumentElement().getAttribute("version"));
        assertEquals("05",xmlText(xml,"tipoIdentificacionProveedor"));assertEquals("0100000000",xmlText(xml,"identificacionProveedor"));
        assertEquals("Proveedor Sintético",xmlText(xml,"razonSocialProveedor"));
        assertEquals("50.00",xmlText(xml,"totalSinImpuestos"));assertEquals("1.00",xmlText(xml,"totalDescuento"));
        assertEquals("57.50",xmlText(xml,"importeTotal"));assertEquals("50.00",xmlText(xml,"precioTotalSinImpuesto"));
        assertEquals("7.50",xmlText(xml,"valor"));assertEquals("30",xmlText(xml,"plazo"));assertEquals("dias",xmlText(xml,"unidadTiempo"));
        assertEquals("15.00",elementText((org.w3c.dom.Element)xml.getElementsByTagName("totalImpuesto").item(0),"tarifa"));
        assertEquals(0,xml.getElementsByTagName("razonSocialComprador").getLength());assertEquals(0,xml.getElementsByTagName("reembolsos").getLength());
        assertEquals(identity.id(),postFiscalDocument(token,key,input,route).identity().id());
        assertEquals(1,countJobs(identity.id(),ISSUANCE));assertEquals(1,countTenantDocuments());
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(1,VertxContextSupport.subscribeAndAwait(()->sequences.read(identity.series())));
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.INVOICE,SriEnvironment.TEST))));
        // Actual type-03 preparation must use the original selected schema.
        byte[] prepared=VertxContextSupport.subscribeAndAwait(()->realPreparation.unsigned(accepted));
        assertArrayEquals(VerifiedWireFixture.serialize(accepted,purchaseMapper),prepared);
        runMappedDocument(accepted,purchaseMapper);assertEquals(RECEIVED,document(accepted).state());
        var signed=artifact(accepted,SIGNED_XML);
        assertEquals(1,xmlDocument(signed).getElementsByTagNameNS("http://www.w3.org/2000/09/xmldsig#","Signature").getLength());
        String record=authorizationRecord("AUTORIZADO",accepted,signed);
        sri.lookupResponse.set(queried->authorizationReply(queried,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        var authorized=document(accepted);assertEquals(AUTHORIZED,authorized.state());
        var wrapper=xmlDocument(artifact(authorized,AUTHORIZED_XML));
        assertEquals(identity.accessKey(),xmlText(wrapper,"numeroAutorizacion"));
        var embedded=xmlDocument(xmlText(wrapper,"comprobante").getBytes(StandardCharsets.UTF_8));
        assertEquals("liquidacionCompra",embedded.getDocumentElement().getTagName());
        assertEquals(identity.accessKey(),xmlText(embedded,"claveAcceso"));assertEquals("57.50",xmlText(embedded,"importeTotal"));
        runRide(authorized,rideRenderer);assertEquals(JobStatus.COMPLETED,rideJob(authorized).status());
        try(var pdf=Loader.loadPDF(artifact(authorized,RIDE_PDF))){
            String text=new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");
            for(String expected:List.of("LIQUIDACIÓN DE COMPRA","Proveedor Sintético","0100000000","PURCHASE-01","57.50",identity.accessKey()))
                assertTrue(text.contains(expected),()->"Missing purchase RIDE field "+expected);
        }
        given().auth().oauth2(token).queryParam("documentType","PURCHASE_SETTLEMENT").queryParam("counterpartyIdentification","0100000000")
                .get("/api/v1/documents").then().statusCode(200).body("items.size()",equalTo(1)).body("items[0].id",equalTo(identity.id().toString()));
        given().auth().oauth2(OidcTokens.token(other,"billing-reader","valid")).get("/api/v1/documents/"+identity.id()).then().statusCode(404);
        given().auth().oauth2(OidcTokens.token(other,"billing-reader","valid")).get(rideUrl(authorized)).then().statusCode(404);
        assertEquals(1,sri.receptions.get());assertEquals(1,sri.lookups.get());
    }

    @Test void invalidPurchaseSupplierTaxAndRequiredPaymentTermFailBeforeAllocation()throws Throwable{
        String route="/api/v1/purchase-settlements",token=OidcTokens.token(tenant,"billing-writer","valid");
        var input=invoiceFixture("purchase-settlement.json");
        var missing=input.deepCopy();((ObjectNode)missing.get("supplier")).remove("legalName");
        assertFiscalError(token,missing,422,"supplier.legalName",route);
        var finalConsumer=input.deepCopy();((ObjectNode)finalConsumer.get("supplier")).put("identificationTypeCode","07").put("identificationNumber","9999999999999");
        assertFiscalError(token,finalConsumer,422,"supplier.identificationTypeCode",route);
        var badTax=input.deepCopy();((ObjectNode)badTax.path("lines").get(0).path("taxes").get(0)).put("rateCode","9999");
        assertFiscalError(token,badTax,422,"lines[0].taxes[0].rateCode",route);
        var badTerm=input.deepCopy();((ObjectNode)badTerm.path("payments").get(0)).remove(List.of("term","timeUnit"));
        assertFiscalError(token,badTerm,422,"payments[0].term",route);
        var unsupported=input.deepCopy();unsupported.putArray("reimbursements");
        assertFiscalError(token,unsupported,422,"reimbursements",route);
        assertEquals(0,countTenantDocuments());assertEquals(0,countTenantJobs());assertEquals(0,countTenantRows("billing.issuance_keys"));
        var site=VertxContextSupport.subscribeAndAwait(()->locations.resolvePoint(tenant,point)).orElseThrow();
        assertEquals(0,VertxContextSupport.subscribeAndAwait(()->sequences.read(FiscalSeries.from(site,DocumentType.PURCHASE_SETTLEMENT,SriEnvironment.TEST))));
        assertEquals(0,sri.receptions.get());assertEquals(0,sri.lookups.get());
        given().accept("application/json").get("/q/openapi?format=json").then().statusCode(200)
                .body("paths.'/api/v1/purchase-settlements'.post.requestBody.content.'application/json'.example.supplier.identificationTypeCode",equalTo("05"));
    }

    @Test void emailExplicitConcurrentReplayUsesOneMockMessageAndExactAuthorizedAttachments()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        String reader=OidcTokens.token(tenant,"billing-reader","valid");
        var doc=authorizeMapped(token,invoiceFixture("invoice-zero.json"),"invoices",invoiceMapper);
        runRide(doc,rideRenderer);
        byte[] xml=artifact(doc,AUTHORIZED_XML),pdf=artifact(doc,RIDE_PDF);
        mailbox.clear();
        String key="email-"+UUID.randomUUID();UUID first,second;
        try(var executor=Executors.newFixedThreadPool(2)){
            var start=new CountDownLatch(1);
            var a=executor.submit(()->{start.await();return requestEmail(token,doc,key);});
            var b=executor.submit(()->{start.await();return requestEmail(token,doc,key);});
            start.countDown();first=a.get(30,TimeUnit.SECONDS);second=b.get(30,TimeUnit.SECONDS);
        }
        assertEquals(first,second);assertEquals(1,countJobs(doc.identity().id(),EMAIL_DELIVERY));
        assertEquals(1,countTenantRows("billing.email_deliveries"));assertEquals(0,mailbox.getTotalMessagesSent());
        var queued=email(doc,first);assertEquals(EmailDelivery.Status.QUEUED,queued.status());assertEquals(0,queued.attempts());
        runEmail(queued,emailTransport,5);
        var sent=email(doc,first);assertEquals(EmailDelivery.Status.SENT,sent.status());
        assertEquals(1,sent.attempts());assertNotNull(sent.lastAttemptAt());assertNotNull(sent.sentAt());
        assertEquals(JobStatus.COMPLETED,lookupJob(sent.jobId()).status());
        assertEquals(queued.messageId(),sent.messageId());
        var messages=mailbox.getMailMessagesSentTo("buyer@example.invalid");
        assertEquals(1,messages.size());assertEquals(1,mailbox.getTotalMessagesSent());
        var message=messages.getFirst();
        assertEquals(List.of("buyer@example.invalid"),message.getTo());
        assertTrue(message.getCc()==null||message.getCc().isEmpty());
        assertTrue(message.getBcc()==null||message.getBcc().isEmpty());
        assertEquals(sent.messageId(),message.getHeaders().get("Message-ID"));
        assertEquals(2,message.getAttachment().size());
        var parts=message.getAttachment();
        assertEquals(doc.identity().accessKey()+".xml",parts.get(0).getName());
        assertEquals("application/xml",parts.get(0).getContentType());
        assertArrayEquals(xml,parts.get(0).getData().getBytes());
        assertEquals(doc.identity().accessKey()+".pdf",parts.get(1).getName());
        assertEquals("application/pdf",parts.get(1).getContentType());
        assertArrayEquals(pdf,parts.get(1).getData().getBytes());
        // Inspect the real Vert.x MIME encoder, not only the logical mock.
        var encoder=new MailEncoder(message,"billing.invalid");
        String mime=encoder.encode();
        assertEquals(sent.messageId(),encoder.getMessageID());
        assertEquals(1,mime.lines().filter(line->line.startsWith("Message-ID:")).count());
        assertTrue(mime.contains("Content-Type: application/xml"));assertTrue(mime.contains("Content-Type: application/pdf"));
        assertTrue(mime.contains(doc.identity().accessKey()+".xml"));assertTrue(mime.contains(doc.identity().accessKey()+".pdf"));
        var view=given().auth().oauth2(reader).get(emailUrl(doc)+"/"+first).then().statusCode(200)
                .body("status",equalTo("SENT")).body("attempts",equalTo(1))
                .body("messageId",equalTo(sent.messageId())).extract().asString();
        assertFalse(view.contains("buyer@example.invalid"));assertFalse(view.contains("idempotencyHash"));
        assertEquals(first,requestEmail(token,doc,key));
        var disabled=new EmailService(documents,artifacts,emails,jobs,tx,clock,false,"billing.invalid");
        assertEquals(first,VertxContextSupport.subscribeAndAwait(()->disabled.accept(caller,doc.identity().id(),key)).id());
        assertEquals("EMAIL_DELIVERY_UNAVAILABLE",assertThrows(UseCaseFailure.class,()->VertxContextSupport.subscribeAndAwait(()->
                disabled.accept(caller,doc.identity().id(),"new-key-while-disabled"))).code());
        assertEquals(1,countJobs(doc.identity().id(),EMAIL_DELIVERY));assertEquals(1,mailbox.getTotalMessagesSent());
        given().auth().oauth2(OidcTokens.token(other,"billing-reader","valid")).get(emailUrl(doc)+"/"+first).then().statusCode(404);
        given().auth().oauth2(OidcTokens.token(other,"billing-writer","valid")).header("Idempotency-Key",key)
                .post(emailUrl(doc)).then().statusCode(404);
        given().auth().oauth2(reader).header("Idempotency-Key","different").post(emailUrl(doc)).then().statusCode(403);
        assertEquals(AUTHORIZED,document(doc).state());assertArrayEquals(xml,artifact(doc,AUTHORIZED_XML));
        assertArrayEquals(pdf,artifact(doc,RIDE_PDF));assertEquals(1,sri.receptions.get());assertEquals(1,sri.lookups.get());
    }

    @Test void emailRejectsMissingArtifactsMissingInvalidOrAmbiguousRecordedRecipientAndOverride()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        mailbox.clear();
        var noPdf=authorizeMapped(token,invoiceFixture("invoice-zero.json"),"invoices",invoiceMapper);
        given().auth().oauth2(token).header("Idempotency-Key","no-pdf").post(emailUrl(noPdf)).then().statusCode(409)
                .body("code",equalTo("ARTIFACTS_NOT_READY"));
        runRide(noPdf,rideRenderer);
        given().auth().oauth2(token).header("Idempotency-Key","submitted").contentType("application/json")
                .body("{\"recipient\":\"different@example.invalid\"}").post(emailUrl(noPdf)).then().statusCode(422);
        given().auth().oauth2(token).post(emailUrl(noPdf)).then().statusCode(400).body("code",equalTo("IDEMPOTENCY_KEY_REQUIRED"));
        var missing=invoiceFixture("invoice-zero.json");((ObjectNode)missing.get("buyer")).remove("email");
        var noEmail=authorizeMapped(token,missing,"invoices",invoiceMapper);runRide(noEmail,rideRenderer);
        given().auth().oauth2(token).header("Idempotency-Key","missing").post(emailUrl(noEmail)).then().statusCode(422)
                .body("code",equalTo("RECIPIENT_EMAIL_UNAVAILABLE"));
        var invalid=invoiceFixture("invoice-zero.json");
        ((ObjectNode)invalid.get("buyer")).put("email","one@example.invalid,two@example.invalid");
        var bad=authorizeMapped(token,invalid,"invoices",invoiceMapper);runRide(bad,rideRenderer);
        given().auth().oauth2(token).header("Idempotency-Key","invalid").post(emailUrl(bad)).then().statusCode(422)
                .body("code",equalTo("RECIPIENT_EMAIL_UNAVAILABLE"));
        var multiple=authorizeMapped(token,invoiceFixture("dispatch-guide.json"),"dispatch-guides",guideMapper);
        runRide(multiple,rideRenderer);
        given().auth().oauth2(token).header("Idempotency-Key","multiple").post(emailUrl(multiple)).then().statusCode(422)
                .body("code",equalTo("RECIPIENT_EMAIL_UNAVAILABLE"));
        assertEquals(0,countTenantRows("billing.email_deliveries"));assertEquals(0,mailbox.getTotalMessagesSent());
    }

    @Test void emailRetriesOnlyProvenPreHandoffAndPreservesArtifactsOnAmbiguityAndExhaustion()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        var doc=authorizeMapped(token,invoiceFixture("invoice-zero.json"),"invoices",invoiceMapper);runRide(doc,rideRenderer);
        byte[] xml=artifact(doc,AUTHORIZED_XML),pdf=artifact(doc,RIDE_PDF);mailbox.clear();
        var delivery=email(doc,requestEmail(token,doc,"retry"));
        var attempts=new AtomicInteger();var observed=new ArrayList<String>();
        EmailTransport retried=payload->{
            observed.add(payload.messageId());
            if(attempts.incrementAndGet()==1)return Uni.createFrom().item(
                    QuarkusEmailTransport.classify(new ConnectException("synthetic pre-connect")));
            return emailTransport.send(payload);
        };
        runEmail(delivery,retried,5);
        var queued=email(doc,delivery.id());
        assertEquals(EmailDelivery.Status.QUEUED,queued.status());assertEquals(1,queued.attempts());assertNull(queued.sendToken());
        assertEquals(0,mailbox.getTotalMessagesSent());
        var retry=lookupJob(delivery.jobId());assertEquals(JobStatus.QUEUED,retry.status());
        assertEquals(clock.instant().plusSeconds(5),retry.dueAt());clock.advance(Duration.ofSeconds(5));
        runEmail(queued,retried,5);
        var sent=email(doc,delivery.id());assertEquals(EmailDelivery.Status.SENT,sent.status());
        assertEquals(2,sent.attempts());assertEquals(List.of(delivery.messageId(),delivery.messageId()),observed);
        assertEquals(1,mailbox.getTotalMessagesSent());
        var ambiguous=email(doc,requestEmail(token,doc,"ambiguous"));
        assertNotEquals(delivery.id(),ambiguous.id());assertNotEquals(delivery.messageId(),ambiguous.messageId());
        runEmail(ambiguous,payload->Uni.createFrom().failure(new IOException("synthetic connection loss")),5);
        var review=email(doc,ambiguous.id());assertEquals(EmailDelivery.Status.REVIEW_REQUIRED,review.status());
        assertEquals(1,review.attempts());assertEquals(JobStatus.COMPLETED,lookupJob(review.jobId()).status());
        assertEquals(ambiguous.id(),requestEmail(token,doc,"ambiguous"));
        assertEquals(2,countJobs(doc.identity().id(),EMAIL_DELIVERY));
        var exhausted=email(doc,requestEmail(token,doc,"exhaust"));
        EmailTransport never=payload->Uni.createFrom().item(EmailTransport.Outcome.TRANSIENT_PRE_HANDOFF);
        runEmail(exhausted,never,2);clock.advance(Duration.ofSeconds(5));runEmail(exhausted,never,2);
        var failed=email(doc,exhausted.id());assertEquals(EmailDelivery.Status.FAILED,failed.status());
        assertEquals(2,failed.attempts());assertEquals(JobStatus.EXHAUSTED,lookupJob(failed.jobId()).status());
        assertEquals(AUTHORIZED,document(doc).state());assertArrayEquals(xml,artifact(doc,AUTHORIZED_XML));
        assertArrayEquals(pdf,artifact(doc,RIDE_PDF));assertEquals(1,mailbox.getTotalMessagesSent());
        assertEquals(EmailTransport.Outcome.AMBIGUOUS,QuarkusEmailTransport.classify(new IOException("synthetic")));
        assertEquals(1,sri.receptions.get());assertEquals(1,sri.lookups.get());
    }

    @Test void emailReclaimedMarkedHandoffGoesToReviewWithoutSecondTransportCall()throws Throwable{
        String token=OidcTokens.token(tenant,"billing-writer","valid");
        var doc=authorizeMapped(token,invoiceFixture("invoice-zero.json"),"invoices",invoiceMapper);runRide(doc,rideRenderer);
        mailbox.clear();
        var delivery=email(doc,requestEmail(token,doc,"recover"));adjustEmailClock(delivery);
        var claims=VertxContextSupport.subscribeAndAwait(()->jobs.claimDue(Set.of(EMAIL_DELIVERY),clock.instant(),LEASE,1000));
        var mine=claims.stream().filter(j->j.id().equals(delivery.jobId())).findFirst().orElseThrow();
        for(var otherJob:claims)if(!otherJob.id().equals(mine.id()))
            assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(otherJob,clock.instant())));
        var original=new EmailWorker(emails,documents,artifacts,jobs,emailTransport,tx,clock,true);
        assertTrue(VertxContextSupport.subscribeAndAwait(()->original.authorizeSend(mine)));
        assertEquals(mine.claimToken(),email(doc,delivery.id()).sendToken());
        // Crash after the durable marker, before any definitive SMTP result.
        clock.advance(Duration.ofSeconds(61));
        var calls=new AtomicInteger();
        runEmail(delivery,payload->{calls.incrementAndGet();return Uni.createFrom().item(EmailTransport.Outcome.ACCEPTED);},5);
        var recovered=email(doc,delivery.id());assertEquals(EmailDelivery.Status.REVIEW_REQUIRED,recovered.status());
        assertEquals(1,recovered.attempts());assertEquals(0,calls.get());assertEquals(0,mailbox.getTotalMessagesSent());
        assertEquals(JobStatus.COMPLETED,lookupJob(recovered.jobId()).status());
        assertFalse(VertxContextSupport.subscribeAndAwait(()->original.authorizeSend(mine)));
        assertEquals(AUTHORIZED,document(doc).state());
    }

    private static String emailUrl(FiscalDocument doc){return "/api/v1/documents/"+doc.identity().id()+"/email-deliveries";}
    private UUID requestEmail(String token,FiscalDocument doc,String key){
        var response=given().auth().oauth2(token).header("Idempotency-Key",key).post(emailUrl(doc)).then()
                .statusCode(202).body("documentId",equalTo(doc.identity().id().toString())).extract().response();
        UUID id=UUID.fromString(response.jsonPath().getString("id"));
        assertEquals(emailUrl(doc)+"/"+id,URI.create(response.getHeader("Location")).getPath());return id;
    }
    private EmailDelivery email(FiscalDocument doc,UUID id)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->emails.findDelivery(tenant,doc.identity().id(),id)).orElseThrow();
    }
    private void adjustEmailClock(EmailDelivery delivery){
        if(clock.instant().isBefore(delivery.createdAt()))clock.advance(Duration.between(clock.instant(),delivery.createdAt()).plusSeconds(1));
    }
    private void runEmail(EmailDelivery target,EmailTransport transport,int maxFailures)throws Throwable{
        adjustEmailClock(target);
        var worker=new EmailWorker(emails,documents,artifacts,jobs,transport,tx,clock,true);
        var scoped=new JobHandler(){
            @Override public JobKind kind(){return EMAIL_DELIVERY;}
            @Override public Uni<Result> handle(BillingJob claim){
                return claim.tenantId().equals(tenant)&&claim.id().equals(target.jobId())?
                        worker.handle(claim):Uni.createFrom().item(new Completed());
            }
        };
        var runner=new JobRunner(jobs,clock,1000,LEASE,maxFailures,Duration.ofSeconds(5),Duration.ofMinutes(5));
        VertxContextSupport.subscribeAndAwait(()->runner.runBatch(List.of(scoped)));
    }

    private FiscalDocument authorizeMapped(String token,ObjectNode input,String route,FiscalWireMapper mapper)throws Throwable{
        var accepted=postFiscalDocument(token,"ride-"+UUID.randomUUID(),input,"/api/v1/"+route);
        // HTTP acceptance uses the real application clock. Long fixture
        // validation/rendering must not leave our controlled worker in the past.
        if(clock.instant().isBefore(accepted.acceptedAt()))
            clock.advance(Duration.between(clock.instant(),accepted.acceptedAt()).plusSeconds(1));
        runMappedDocument(accepted,mapper);assertEquals(RECEIVED,document(accepted).state());
        String record=authorizationRecord("AUTORIZADO",accepted,artifact(accepted,SIGNED_XML));
        sri.lookupResponse.set(key->authorizationReply(key,record));runLookup(accepted,DEFAULT_LOOKUP,5);
        var authorized=document(accepted);assertEquals(AUTHORIZED,authorized.state());return authorized;
    }
    private RideWorker rideWorker(RideRenderer renderer){return new RideWorker(documents,artifacts,jobs,renderer,tx,clock);}
    private void runRide(FiscalDocument target,RideRenderer renderer)throws Throwable{
        var worker=rideWorker(renderer);
        var scoped=new JobHandler(){
            @Override public JobKind kind(){return RIDE_RENDER;}
            @Override public Uni<Result> handle(BillingJob claim){
                return claim.tenantId().equals(tenant)&&claim.documentId().equals(target.identity().id())?
                        worker.handle(claim):Uni.createFrom().item(new Completed());
            }
        };
        var runner=new JobRunner(jobs,clock,1000,LEASE,5,Duration.ofSeconds(5),Duration.ofMinutes(5));
        VertxContextSupport.subscribeAndAwait(()->runner.runBatch(List.of(scoped)));
    }
    private BillingJob claimRide(FiscalDocument doc)throws Throwable{
        var claimed=VertxContextSupport.subscribeAndAwait(()->jobs.claimDue(Set.of(RIDE_RENDER),clock.instant(),LEASE,1000));
        BillingJob wanted=null;
        for(var job:claimed){
            if(tenant.equals(job.tenantId())&&doc.identity().id().equals(job.documentId())){assertNull(wanted);wanted=job;}
            else assertTrue(VertxContextSupport.subscribeAndAwait(()->jobs.complete(job,clock.instant())));
        }
        return Objects.requireNonNull(wanted,"Target render must be due.");
    }
    private BillingJob rideJob(FiscalDocument doc)throws Throwable{
        UUID id=VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select id from billing.billing_jobs where tenant_id=:tenant and document_id=:doc and kind='RIDE_RENDER'",UUID.class)
                        .setParameter("tenant",tenant).setParameter("doc",doc.identity().id()).getSingleResult())));
        return lookupJob(id);
    }
    private long artifactCount(FiscalDocument doc,ArtifactKind kind)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->artifacts.listMetadata(tenant,doc.identity().id()))
                .stream().filter(a->a.kind()==kind).count();
    }
    private static String rideUrl(FiscalDocument doc){return "/api/v1/documents/"+doc.identity().id()+"/artifacts/ride-pdf";}

    private ObjectNode invoiceFixture(String name)throws IOException{
        var body=(ObjectNode)json.readTree(Files.readString(Path.of("docs/fixtures",name)));
        body.put("issuerId",issuer.toString());body.put("emissionPointId",point.toString());return body;
    }
    private FiscalDocument postInvoice(String token,String key,JsonNode body)throws Throwable{
        return postFiscalDocument(token,key,body,"/api/v1/invoices");
    }
    private FiscalDocument postFiscalDocument(String token,String key,JsonNode body,String route)throws Throwable{
        var response=given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key",key)
                .body(json.writeValueAsString(body)).post(route).then().statusCode(202).extract().response();
        UUID id=UUID.fromString(response.jsonPath().getString("id"));
        assertEquals("/api/v1/documents/"+id,URI.create(response.getHeader("Location")).getPath());
        return VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,id)).orElseThrow();
    }
    private void assertInvoiceError(String token,JsonNode body,int status,String field)throws Exception{
        assertFiscalError(token,body,status,field,"/api/v1/invoices");
    }
    private void assertFiscalError(String token,JsonNode body,int status,String field,String route)throws Exception{
        given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key","invalid-"+UUID.randomUUID())
                .body(json.writeValueAsString(body)).post(route).then().statusCode(status)
                .body("errors[0].field",equalTo(field));
    }
    private void setIssuerEnvironment(SriEnvironment environment)throws Throwable{
        VertxContextSupport.subscribeAndAwait(()->issuers.update(tenant,issuer,i->new Issuer(i.id(),i.tenantId(),i.taxId(),i.legalName(),
                i.tradeName(),i.headOfficeAddress(),i.accountingRequired(),i.specialTaxpayerNumber(),i.withholdingAgentCode(),
                i.rimpeTaxpayer(),environment,i.status(),i.createdAt(),Instant.now())));
    }
    private void rotateFixtureCredential()throws Throwable{
        byte[] material=Files.readAllBytes(archive);char[] password=PASSWORD.toCharArray();
        try {certificate=VertxContextSupport.subscribeAndAwait(()->protector.protect(tenant,issuer,UUID.randomUUID(),material,password)
                .chain(certificates::replace)).id();}
        finally {Arrays.fill(material,(byte)0);Arrays.fill(password,'\0');}
    }
    private void runMappedInvoice(FiscalDocument accepted)throws Throwable{runMappedDocument(accepted,invoiceMapper);}
    private void runMappedDocument(FiscalDocument accepted,FiscalWireMapper mapper)throws Throwable{
        runMappedDocument(accepted,mapper,sri.gateway,runner,null);
    }
    private void runMappedDocument(FiscalDocument accepted,FiscalWireMapper mapper,String providerTaxId)throws Throwable{
        runMappedDocument(accepted,mapper,sri.gateway,runner,providerTaxId);
    }
    private void runMappedDocument(FiscalDocument accepted,FiscalWireMapper mapper,SriGateway gateway,JobRunner jobRunner)throws Throwable{
        runMappedDocument(accepted,mapper,gateway,jobRunner,null);
    }
    private void runMappedDocument(FiscalDocument accepted,FiscalWireMapper mapper,SriGateway gateway,JobRunner jobRunner,String providerTaxId)throws Throwable{
        assertEquals(accepted.identity().series().documentType(),mapper.type());
        if(clock.instant().isBefore(accepted.acceptedAt()))
            clock.advance(Duration.between(clock.instant(),accepted.acceptedAt()).plusSeconds(1));
        var selected=providerTaxId==null?realPreparation:new XmlSigningPreparation(
                new FiscalXmlAdapter(wireMappers,true,Optional.of(providerTaxId)),fiscalSigner);
        var mappedWorker=new IssuanceWorker(coordinator,selected,gateway);
        VertxContextSupport.subscribeAndAwait(()->jobRunner.runBatch(List.of(mappedWorker)));
    }
    private static org.w3c.dom.Document xmlDocument(byte[] bytes)throws Exception{
        var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }
    private static String xmlText(org.w3c.dom.Document xml,String name){return xml.getElementsByTagName(name).item(0).getTextContent();}
    private static String elementText(org.w3c.dom.Element xml,String name){return xml.getElementsByTagName(name).item(0).getTextContent();}

    private String httpBody(String amount){return "{\"issuerId\":\""+issuer+"\",\"emissionPointId\":\""+point+
            "\",\"issueDate\":\"2025-02-07\",\"amount\":"+amount+"}";}
    private IssuanceCommand command(String amount){return new IssuanceCommand(issuer,point,DocumentType.INVOICE,
            LocalDate.of(2025,2,7),Map.of("amount",new BigDecimal(amount)));}
    private static IssuanceValidation validator(){return (cmd,site)->Uni.createFrom().item(cmd.businessData());}
    private FiscalDocument acceptNew()throws Throwable{return accept(command("12.5"),"fixture-"+UUID.randomUUID(),validator());}
    private FiscalDocument accept(IssuanceCommand command,String key,IssuanceValidation validation)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->service.accept(caller,command,key,validation,Duration.ZERO)).document();
    }
    private FiscalDocument acceptOnThread(IssuanceCommand command,String key,IssuanceValidation validation)throws Exception{
        try{return accept(command,key,validation);}catch(Throwable t){throw t instanceof Exception e?e:new RuntimeException(t);}
    }
    private JobRunner.BatchResult run()throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->runner.runBatch(List.of(worker)));
    }
    private BillingJob claim(FiscalDocument doc)throws Throwable{
        var claimed=VertxContextSupport.subscribeAndAwait(()->jobs.claimDue(Set.of(ISSUANCE),clock.instant(),LEASE,1));
        assertEquals(1,claimed.size());assertEquals(doc.identity().id(),claimed.getFirst().documentId());return claimed.getFirst();
    }
    private IssuanceCoordinator.Permit permitOnThread(BillingJob job)throws Exception{
        try{return VertxContextSupport.subscribeAndAwait(()->coordinator.authorizeSend(job));}
        catch(Throwable t){throw t instanceof Exception e?e:new RuntimeException(t);}
    }
    private byte[] prepareAndStore(FiscalDocument doc,BillingJob claim)throws Throwable {
        var unsigned=VertxContextSupport.subscribeAndAwait(()->preparation.unsigned(doc));
        assertArrayEquals(unsigned,VertxContextSupport.subscribeAndAwait(()->coordinator.storePrepared(claim,UNSIGNED_XML,unsigned)).orElseThrow());
        var signed=VertxContextSupport.subscribeAndAwait(()->preparation.sign(doc,certificate,unsigned));
        assertArrayEquals(signed,VertxContextSupport.subscribeAndAwait(()->coordinator.storePrepared(claim,SIGNED_XML,signed)).orElseThrow());
        return signed;
    }
    private IssuanceMetadata metadata(FiscalDocument doc)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->issuance.findMetadata(tenant,doc.identity().id())).orElseThrow();
    }
    private FiscalDocument document(FiscalDocument doc)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,doc.identity().id())).orElseThrow();
    }
    private byte[] artifact(FiscalDocument doc,ArtifactKind kind)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->artifacts.read(tenant,doc.identity().id(),kind)).orElseThrow().bytes();
    }
    private long countJobs(UUID doc,JobKind kind)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select count(*) from billing.billing_jobs where tenant_id=:tenant and document_id=:doc and kind=:kind",Long.class)
                        .setParameter("tenant",tenant).setParameter("doc",doc).setParameter("kind",kind.name()).getSingleResult())));
    }
    private long countTenantDocuments()throws Throwable{return countTenantRows("billing.fiscal_documents");}
    private long countTenantJobs()throws Throwable{return countTenantRows("billing.billing_jobs");}
    private long countTenantRows(String table)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select count(*) from "+table+" where tenant_id=:tenant",Long.class)
                        .setParameter("tenant",tenant).getSingleResult())));
    }
    private BillingJob issuanceJob(FiscalDocument doc)throws Throwable{
        UUID id=VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select id from billing.billing_jobs where tenant_id=:tenant and document_id=:doc and kind='ISSUANCE'",UUID.class)
                        .setParameter("tenant",tenant).setParameter("doc",doc.identity().id()).getSingleResult())));
        return VertxContextSupport.subscribeAndAwait(()->jobs.findJob(tenant,id)).orElseThrow();
    }
    private BillingJob outstandingIssuance(FiscalDocument doc)throws Throwable{
        UUID id=VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select id from billing.billing_jobs where tenant_id=:tenant and document_id=:doc and kind='ISSUANCE' and status in ('QUEUED','CLAIMED')",UUID.class)
                        .setParameter("tenant",tenant).setParameter("doc",doc.identity().id()).getSingleResult())));
        return lookupJob(id);
    }
    private IssuanceRetryService retryService(){return new IssuanceRetryService(documents,issuance,jobs,tx,clock);}
    private boolean terminalIssuanceFailure(BillingJob job,boolean retryable)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->jobs.fail(job,clock.instant(),FailureCategory.HANDLER_FAILURE,retryable,
                new RetryPolicy(1,Duration.ofSeconds(5),Duration.ofMinutes(5))));
    }
    private void forceTerminalRollback(){
        QuarkusMock.installMockForType(new IssuanceCoordinator(documents,issuance,jobs,artifacts,tx,clock){
            @Override public Uni<Boolean> finalizeFailure(BillingJob job,Instant at,JobStatus status,FailureCategory category,
                                                           java.util.function.Supplier<Uni<Boolean>> update){
                return super.finalizeFailure(job,at,status,category,update)
                        .chain(won->Uni.createFrom().failure(new IllegalStateException("rollback terminal issuance fixture")));
            }
        },IssuanceCoordinator.class);
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> value;
        MutableClock(Instant initial){value=new AtomicReference<>(initial);}
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
        @Override public Instant instant(){return value.get();}
        void advance(Duration duration){value.updateAndGet(i->i.plus(duration));}
    }

    /** Test-only local preparation; does not claim fiscal schema or signature validity. */
    static final class FakePreparation implements IssuancePreparation {
        final AtomicInteger unsignedCalls=new AtomicInteger(),signCalls=new AtomicInteger();
        volatile Runnable beforeUnsigned;
        volatile boolean fail;
        @Override public Uni<byte[]> unsigned(FiscalDocument doc){
            unsignedCalls.incrementAndGet();
            if(fail)return Uni.createFrom().failure(new Failure(ReviewReason.INVALID_XML));
            if(beforeUnsigned!=null)beforeUnsigned.run();
            String xml="<factura id=\"comprobante\" version=\"1.1.0\"><infoTributaria><ambiente>1</ambiente><claveAcceso>"+
                    doc.identity().accessKey()+"</claveAcceso><codDoc>01</codDoc></infoTributaria><infoFactura><importeTotal>"+
                    doc.snapshot().fiscalData().get("amount")+"</importeTotal></infoFactura></factura>";
            return Uni.createFrom().item(xml.getBytes(StandardCharsets.UTF_8));
        }
        @Override public Uni<byte[]> sign(FiscalDocument doc,UUID version,byte[] unsigned){
            signCalls.incrementAndGet();
            String signed=new String(unsigned,StandardCharsets.UTF_8).replace("</factura>",
                    "<ds:Signature xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\"/></factura>");
            return Uni.createFrom().item(signed.getBytes(StandardCharsets.UTF_8));
        }
        @Override public Uni<Void> validateSigned(FiscalDocument doc,byte[] signed){
            if(!new String(signed,StandardCharsets.UTF_8).contains("<ds:Signature"))
                return Uni.createFrom().failure(new Failure(ReviewReason.INVALID_XML));
            return Uni.createFrom().voidItem();
        }
    }

    static final class LoopbackSri implements AutoCloseable {
        enum Mode { RECEIVED,RETURNED,KEY_REGISTERED,CLOSE_AFTER_REQUEST,READ_TIMEOUT,REGISTER_ONCE,REGISTER_THEN_DROP }
        final AtomicReference<Mode> mode=new AtomicReference<>(Mode.RECEIVED);
        final AtomicInteger receptions=new AtomicInteger(),lookups=new AtomicInteger();
        final AtomicReference<Function<String,String>> lookupResponse=new AtomicReference<>(key->null);
        final List<String> queriedKeys=Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<String> registrationCode = new AtomicReference<>("43");
        final Map<String,byte[]> registrations = new ConcurrentHashMap<>();
        final List<byte[]> received=Collections.synchronizedList(new ArrayList<>());
        final HttpServer server;
        final ExecutorService executor;
        final SriSoapGateway gateway;

        LoopbackSri()throws IOException{
            server=HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),0);
            executor=Executors.newVirtualThreadPerTaskExecutor();server.setExecutor(executor);
            server.createContext("/receive",exchange->{
                try {
                    byte[] request=exchange.getRequestBody().readAllBytes();
                    byte[] xml=Base64.getDecoder().decode(xmlValue(request,"xml"));
                    received.add(xml);receptions.incrementAndGet();
                    if(mode.get()==Mode.CLOSE_AFTER_REQUEST)return;
                    if(mode.get()==Mode.READ_TIMEOUT){Thread.sleep(1000);return;}
                    String key=xmlValue(xml,"claveAcceso");
                    Mode replyMode=mode.get();
                    if (replyMode==Mode.REGISTER_ONCE || replyMode==Mode.REGISTER_THEN_DROP) {
                        boolean duplicate=registrations.putIfAbsent(key, xml)!=null;
                        if (replyMode==Mode.REGISTER_THEN_DROP) return;
                        replyMode=duplicate ? Mode.KEY_REGISTERED : Mode.RECEIVED;
                    }
                    String contents=switch(replyMode){
                        case RECEIVED->"<estado>RECIBIDA</estado><comprobantes/>";
                        case RETURNED,KEY_REGISTERED->"<estado>DEVUELTA</estado><comprobantes><comprobante><claveAcceso>"+key+
                                "</claveAcceso><mensajes><mensaje><identificador>"+(replyMode==Mode.RETURNED?"35":registrationCode.get())+
                                "</identificador><mensaje>Mensaje sintético</mensaje><tipo>ERROR</tipo></mensaje></mensajes></comprobante></comprobantes>";
                        default->throw new IllegalStateException();
                    };
                    reply(exchange,"<r:validarComprobanteResponse xmlns:r=\"http://ec.gob.sri.ws.recepcion\"><RespuestaRecepcionComprobante>"+
                            contents+"</RespuestaRecepcionComprobante></r:validarComprobanteResponse>");
                } catch(Exception ignored){} finally {exchange.close();}
            });
            server.createContext("/lookup",exchange->{
                try {
                    String key=xmlValue(exchange.getRequestBody().readAllBytes(),"claveAccesoComprobante");
                    queriedKeys.add(key);lookups.incrementAndGet();
                    String payload=lookupResponse.get().apply(key);
                    if(payload!=null)reply(exchange,payload);
                } catch(Exception ignored){} finally{exchange.close();}
            });
            server.start();
            var receive=URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/receive");
            var lookup=URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/lookup");
            var timeout=Duration.ofSeconds(2);
            gateway=new SriSoapGateway(receive,receive,lookup,lookup,timeout,timeout,timeout,timeout,1024*1024);
        }
        byte[] lastReceipt(){return received.getLast().clone();}
        private static void reply(com.sun.net.httpserver.HttpExchange exchange,String payload)throws IOException{
            byte[] body=("<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body>"+payload+
                    "</soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","text/xml");
            exchange.sendResponseHeaders(200,body.length);
            try(var out=exchange.getResponseBody()){out.write(body);}
        }
        private static String xmlValue(byte[] bytes,String element)throws Exception{
            var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes)).getElementsByTagName(element).item(0).getTextContent();
        }
        @Override public void close(){gateway.close();server.stop(0);executor.shutdownNow();}
    }
}
