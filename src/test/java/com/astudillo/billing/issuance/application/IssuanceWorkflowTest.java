package com.astudillo.billing.issuance.application;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.*;
import com.astudillo.billing.certificate.application.*;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.adapter.http.FixtureIssuanceResource;
import com.astudillo.billing.issuance.domain.*;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.*;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.numbering.application.*;
import com.astudillo.billing.numbering.domain.FiscalSeries;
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
    @Inject IssuanceRepository issuance;
    @Inject JobRepository jobs;
    @Inject ArtifactRepository artifacts;
    @Inject TransactionRunner tx;
    @Inject IssuanceService service;
    @Inject Vertx vertx;

    UUID tenant,other,issuer,point,certificate;
    String taxId;
    CallerContext caller;
    MutableClock clock;
    IssuanceCoordinator coordinator;
    FakePreparation preparation;
    LoopbackSri sri;
    IssuanceWorker worker;
    JobRunner runner;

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
            @Override public Uni<Boolean> isCurrentClaim(BillingJob j,Instant n){throw new UnsupportedOperationException();}
            @Override public Uni<Boolean> lockCurrentClaim(BillingJob j,Instant n){throw new UnsupportedOperationException();}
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
    }

    @Test void httpContractAndBoundedWaitUseTheSameScopedStatusResource()throws Throwable {
        String token=OidcTokens.token(tenant,"billing-writer","valid"),foreign=OidcTokens.token(other,"billing-reader","valid");
        String key="http-"+UUID.randomUUID();
        String body=httpBody("12.50");
        var initial=given().auth().oauth2(token).contentType("application/json").header("Idempotency-Key",key)
                .body(body).post("/api/v1/fixture-issuance").then().statusCode(202).body("status",equalTo("QUEUED")).extract();
        String id=initial.path("id");
        String location="/api/v1/documents/"+id;
        assertTrue(initial.header("Location").endsWith(location));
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
        enum Mode { RECEIVED,RETURNED,KEY_REGISTERED,CLOSE_AFTER_REQUEST }
        final AtomicReference<Mode> mode=new AtomicReference<>(Mode.RECEIVED);
        final AtomicInteger receptions=new AtomicInteger(),lookups=new AtomicInteger();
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
                    String key=xmlValue(xml,"claveAcceso");
                    String contents=switch(mode.get()){
                        case RECEIVED->"<estado>RECIBIDA</estado><comprobantes/>";
                        case RETURNED,KEY_REGISTERED->"<estado>DEVUELTA</estado><comprobantes><comprobante><claveAcceso>"+key+
                                "</claveAcceso><mensajes><mensaje><identificador>"+(mode.get()==Mode.RETURNED?"35":"43")+
                                "</identificador><mensaje>Mensaje sintético</mensaje><tipo>ERROR</tipo></mensaje></mensajes></comprobante></comprobantes>";
                        default->throw new IllegalStateException();
                    };
                    reply(exchange,"<r:validarComprobanteResponse xmlns:r=\"http://ec.gob.sri.ws.recepcion\"><RespuestaRecepcionComprobante>"+
                            contents+"</RespuestaRecepcionComprobante></r:validarComprobanteResponse>");
                } catch(Exception ignored){} finally {exchange.close();}
            });
            server.createContext("/lookup",exchange->{
                lookups.incrementAndGet();exchange.close();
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
