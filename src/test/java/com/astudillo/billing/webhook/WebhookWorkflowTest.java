package com.astudillo.billing.webhook;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.event.application.DocumentEventRepository;
import com.astudillo.billing.event.domain.DocumentEvent;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.job.application.*;
import com.astudillo.billing.job.domain.*;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.numbering.application.*;
import com.astudillo.billing.shared.application.TransactionRunner;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import com.astudillo.billing.webhook.application.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import org.junit.jupiter.api.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.security.SecureRandom;
import static com.astudillo.billing.document.domain.DocumentState.*;
import static com.astudillo.billing.document.domain.TransitionCommand.Signal.*;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class WebhookWorkflowTest {
    @Inject TenantRegistry tenants;
    @Inject IssuerRepository issuers;
    @Inject LocationRepository locations;
    @Inject SequenceService sequences;
    @Inject AccessKeyGenerator keys;
    @Inject DocumentRepository documents;
    @Inject DocumentEventRepository events;
    @Inject WebhookSubscriptionRepository subscriptions;
    @Inject WebhookDeliveryRepository deliveries;
    @Inject WebhookSecrets secrets;
    @Inject WebhookTransport transport;
    @Inject JobRepository jobs;
    @Inject TransactionRunner tx;
    @Inject ObjectMapper json;
    UUID tenant,other,issuer,otherIssuer,point;
    String admin,foreign;
    ControlledClock clock;
    Receiver receiver;

    @BeforeEach void setup()throws Throwable{
        tenant=UUID.randomUUID();other=UUID.randomUUID();issuer=UUID.randomUUID();otherIssuer=UUID.randomUUID();point=UUID.randomUUID();
        clock=new ControlledClock(Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(1));
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(tenant,"Synthetic webhook tenant",true)));
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(other,"Other",true)));
        insertIssuer(tenant,issuer);insertIssuer(other,otherIssuer);
        UUID establishment=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(()->locations.insertEstablishment(new Establishment(establishment,tenant,issuer,
                "001","Local",RecordStatus.ACTIVE,clock.instant(),clock.instant())));
        VertxContextSupport.subscribeAndAwait(()->locations.insertPoint(new EmissionPoint(point,tenant,establishment,"002",null,
                RecordStatus.ACTIVE,clock.instant(),clock.instant())));
        admin=OidcTokens.token(tenant,"billing-admin","valid");foreign=OidcTokens.token(other,"billing-admin","valid");
        receiver=new Receiver();
    }
    @AfterEach void close(){if(receiver!=null)receiver.close();}
    private void insertIssuer(UUID tenant,UUID issuer)throws Throwable{
        String ruc="01"+String.format(Locale.ROOT,"%011d",new SecureRandom().nextLong(100_000_000_000L));
        VertxContextSupport.subscribeAndAwait(()->issuers.insert(new Issuer(issuer,tenant,ruc,"Synthetic issuer",null,"Local",
                true,null,null,false,SriEnvironment.TEST,RecordStatus.ACTIVE,clock.instant(),clock.instant())));
    }

    @Test void exactBytesStableIdRotatedSecretAndWorkerRestartAcrossRetry()throws Throwable{
        var sub=create(List.of("document.processing"),issuer);
        var stored=VertxContextSupport.subscribeAndAwait(()->subscriptions.findSubscription(tenant,sub.id())).orElseThrow();
        assertFalse(new String(stored.secret().ciphertext(),StandardCharsets.UTF_8).contains(sub.secret()));
        assertFalse(given().auth().oauth2(admin).get(path(sub.id())).then().statusCode(200).extract().asString().contains(sub.secret()));
        assertFalse(given().auth().oauth2(admin).get("/api/v1/webhooks").then().statusCode(200).extract().asString().contains("secret"));
        given().auth().oauth2(foreign).get(path(sub.id())).then().statusCode(404);

        var doc=accept();assertEquals(1,feed().size()); // envelope exists with no matching subscription
        assertEquals(0,deliveryItems(sub.id()).size());
        var processing=transition(doc,CLAIM).document();assertEquals(PROCESSING,processing.state());
        var feed=feed();assertEquals(2,feed.size());var event=feed.getLast();assertEquals("document.processing",event.type());
        assertEquals(event.id(),history(processing).getLast().id());
        assertEquals(1,deliveryItems(sub.id()).size());
        receiver.codes.add(503);receiver.codes.add(204);
        run(3);assertEquals(1,receiver.calls.size());
        var first=receiver.calls.getFirst();assertHeaders(first,event,1,sub.secret());
        var d=deliveryItems(sub.id()).getFirst();
        assertEquals("QUEUED",d.get("status"));assertEquals(1,((Number)d.get("attemptCount")).intValue());assertEquals(503,d.get("httpCode"));

        String rotated=given().auth().oauth2(admin).post(path(sub.id())+"/rotate-secret").then().statusCode(200)
                .extract().jsonPath().getString("secret");
        assertNotEquals(sub.secret(),rotated);
        assertNotEquals(stored.secret().version(),VertxContextSupport.subscribeAndAwait(()->subscriptions.findSubscription(tenant,sub.id())).orElseThrow().secret().version());
        clock.advance(5);run(3); // a new runner and worker instance reads the same PostgreSQL job
        assertEquals(2,receiver.calls.size());
        var second=receiver.calls.getLast();assertHeaders(second,event,2,rotated);
        assertArrayEquals(first.body(),second.body());assertEquals(first.eventId(),second.eventId());
        d=deliveryItems(sub.id()).getFirst();
        assertEquals("COMPLETED",d.get("status"));assertEquals(2,((Number)d.get("attemptCount")).intValue());assertEquals(204,d.get("httpCode"));
        assertEquals(List.of("RETRYABLE","SUCCEEDED"),outcomes(UUID.fromString(d.get("id").toString())));
        clock.advance(120);run(3);assertEquals(2,receiver.calls.size());
        assertEquals(processing,VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,doc.identity().id())).orElseThrow());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->events.findEvent(other,event.id())).isEmpty());
        assertTrue(VertxContextSupport.subscribeAndAwait(()->events.after(other,0,100)).isEmpty());
        assertFalse(given().auth().oauth2(admin).get(path(sub.id())+"/deliveries").then().statusCode(200).extract().asString().contains(rotated));
    }

    @Test void rollbacksDuplicatePublicationDisabledSubscriptionsAndTenantRoles()throws Throwable{
        var sub=create(List.of("document.queued"),null);
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(()->tx.inTransaction(()->
                insert().chain(doc->Uni.createFrom().failure(new IllegalStateException("rollback fixture"))))));
        assertTrue(feed().isEmpty());assertEquals(0,deliveryItems(sub.id()).size());run(3);assertTrue(receiver.calls.isEmpty());
        var doc=accept();var event=feed().getFirst();var transition=history(doc).getFirst();
        VertxContextSupport.subscribeAndAwait(()->tx.inTransaction(()->events.append(doc,transition)));
        VertxContextSupport.subscribeAndAwait(()->tx.inTransaction(()->deliveries.schedule(event,issuer)));
        assertEquals(1,feed().size());assertEquals(1,deliveryItems(sub.id()).size());
        given().auth().oauth2(admin).delete(path(sub.id())).then().statusCode(204);
        given().auth().oauth2(admin).delete(path(sub.id())).then().statusCode(204);
        given().auth().oauth2(admin).get(path(sub.id())).then().statusCode(200).body("enabled",equalTo(false));
        run(3);assertTrue(receiver.calls.isEmpty());assertEquals("DISABLED",deliveryItems(sub.id()).getFirst().get("status"));
        accept();assertEquals(2,feed().size());assertEquals(1,deliveryItems(sub.id()).size());
        given().auth().oauth2(admin).contentType("application/json").body(Map.of("enabled",true,"issuerId",issuer))
                .patch(path(sub.id())).then().statusCode(200).body("enabled",equalTo(true));
        accept();assertEquals(3,feed().size());assertEquals(2,deliveryItems(sub.id()).size());run(3);assertEquals(1,receiver.calls.size());
        given().auth().oauth2(foreign).get(path(sub.id())+"/deliveries").then().statusCode(404);
        given().auth().oauth2(foreign).contentType("application/json").body(Map.of("enabled",false)).patch(path(sub.id())).then().statusCode(404);
        given().auth().oauth2(foreign).post(path(sub.id())+"/rotate-secret").then().statusCode(404);
        given().auth().oauth2(admin).contentType("application/json").body(Map.of("name","foreign issuer","url",receiver.url(),
                "issuerId",otherIssuer.toString(),"eventTypes",List.of("document.queued"))).post("/api/v1/webhooks").then().statusCode(404);
        given().auth().oauth2(admin).contentType("application/json").body(Map.of("eventTypes",List.of("unknown"))).patch(path(sub.id())).then().statusCode(422);
        given().auth().oauth2(admin).contentType("application/json").body(Map.of("name","bad destination","url","https://unapproved.example.invalid/",
                "eventTypes",List.of("document.queued"))).post("/api/v1/webhooks").then().statusCode(422);
        for(String role:List.of("billing-reader","billing-writer")){
            String token=OidcTokens.token(tenant,role,"valid");
            given().auth().oauth2(token).get("/api/v1/webhooks").then().statusCode(403);
            given().auth().oauth2(token).delete(path(sub.id())).then().statusCode(403);
        }
        assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,doc.identity().id())).orElseThrow().state());
    }

    @Test void permanentHttpFailuresRedirectsAndBoundedExhaustionDoNotChangeFiscalState()throws Throwable{
        var sub=create(List.of("document.queued"),null);
        var first=accept();receiver.codes.add(400);run(3);
        assertEquals("FAILED",deliveryItems(sub.id()).getFirst().get("status"));
        clock.advance(60);run(3);assertEquals(1,receiver.calls.size());

        var redirect=accept();receiver.codes.add(302);run(3);assertEquals(2,receiver.calls.size());
        assertEquals(0,receiver.redirected);
        var third=accept();receiver.codes.addAll(List.of(503,429,408));run(3);
        clock.advance(5);run(3);clock.advance(10);run(3);
        assertEquals(5,receiver.calls.size());
        var exhausted=deliveryItems(sub.id()).stream().filter(d->"EXHAUSTED".equals(d.get("status"))).findFirst().orElseThrow();
        assertEquals(3,((Number)exhausted.get("attemptCount")).intValue());
        assertEquals(408,exhausted.get("httpCode"));
        assertEquals(List.of("RETRYABLE","RETRYABLE","RETRYABLE"),outcomes(UUID.fromString(exhausted.get("id").toString())));
        clock.advance(600);run(3);assertEquals(5,receiver.calls.size());
        for(var doc:List.of(first,redirect,third))
            assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(()->documents.findDocument(tenant,doc.identity().id())).orElseThrow().state());
    }

    private record Created(UUID id,String secret){}
    private Created create(List<String> types,UUID issuer){
        var body=new LinkedHashMap<String,Object>();body.put("name","Local receiver");body.put("url",receiver.url());
        body.put("eventTypes",types);if(issuer!=null)body.put("issuerId",issuer);
        var response=given().auth().oauth2(admin).contentType("application/json").body(body).post("/api/v1/webhooks")
                .then().statusCode(201).extract().response();
        UUID id=UUID.fromString(response.jsonPath().getString("id"));
        assertEquals(path(id),java.net.URI.create(response.header("Location")).getPath());
        return new Created(id,response.jsonPath().getString("secret"));
    }
    private FiscalDocument accept()throws Throwable{return VertxContextSupport.subscribeAndAwait(()->tx.inTransaction(this::insert));}
    private Uni<FiscalDocument> insert(){
        return locations.resolvePoint(tenant,point).chain(site->sequences.allocate(tenant,issuer,point,DocumentType.INVOICE,SriEnvironment.TEST)
                .chain(allocation->{
                    var date=LocalDate.parse("2026-02-07");var key=keys.generate(date,allocation.series(),allocation.number(),"01234567");
                    var identity=new DocumentIdentity(UUID.randomUUID(),allocation.series(),date,String.format(Locale.ROOT,"%09d",allocation.number()),
                            key.accessKey(),key.numericCode(),"1.1.0");
                    var snapshot=new FiscalSnapshot(FiscalSnapshot.IssuerSnapshot.from(site.orElseThrow()),
                            Map.of("buyer",Map.of("legalName","BUYER-REDACTION-SENTINEL","identificationNumber","0100000000")));
                    return documents.insert(FiscalDocument.accepted(identity,snapshot,clock.instant()),"fixture-writer","acceptance");
                }));
    }
    private DocumentRepository.TransitionResult transition(FiscalDocument doc,TransitionCommand.Signal signal)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->documents.transition(tenant,doc.identity().id(),doc.version(),doc.state(),
                new TransitionCommand(signal,null,null,List.of(),"fixture-worker","local",clock.instant())));
    }
    private List<DocumentTransition> history(FiscalDocument doc)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->documents.history(tenant,doc.identity().id()));
    }
    private List<DocumentEvent> feed()throws Throwable{return VertxContextSupport.subscribeAndAwait(()->events.after(tenant,0,100));}
    private List<Map<String,Object>> deliveryItems(UUID subscription){
        return given().auth().oauth2(admin).get(path(subscription)+"/deliveries").then().statusCode(200).extract().jsonPath().getList("items");
    }
    private List<String> outcomes(UUID delivery)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select outcome from billing.webhook_attempts where tenant_id=:tenant and delivery_id=:delivery order by attempt_number",String.class)
                        .setParameter("tenant",tenant).setParameter("delivery",delivery).getResultList())));
    }
    private void run(int maximum)throws Throwable{
        var worker=new WebhookWorker(deliveries,jobs,secrets,transport,clock);
        var scoped=new JobHandler(){
            @Override public JobKind kind(){return JobKind.WEBHOOK_DELIVERY;}
            @Override public Uni<Result> handle(BillingJob job){
                return tenant.equals(job.tenantId())?worker.handle(job):Uni.createFrom().item(new Completed());
            }
        };
        var runner=new JobRunner(jobs,clock,1000,Duration.ofSeconds(60),maximum,Duration.ofSeconds(5),Duration.ofMinutes(1));
        VertxContextSupport.subscribeAndAwait(()->runner.runBatch(List.of(scoped)));
    }
    private void assertHeaders(Receiver.Call call,DocumentEvent event,int attempt,String secret)throws Exception{
        assertEquals("application/json",call.contentType());assertEquals(event.type(),call.event());
        assertEquals(event.id().toString(),call.eventId());assertEquals(Integer.toString(attempt),call.attempt());
        assertArrayEquals(event.payload(),call.body());
        var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        assertEquals(HexFormat.of().formatHex(mac.doFinal(call.body())),call.signature());
        var body=json.readTree(call.body());
        var fields=new HashSet<String>();body.fieldNames().forEachRemaining(fields::add);
        assertEquals(Set.of("schemaVersion","eventId","type","occurredAt","documentId","issuerId","documentType","status"),fields);
        assertEquals(1,body.path("schemaVersion").asInt());assertEquals(event.id().toString(),body.path("eventId").asText());
        assertEquals(event.occurredAt(),Instant.parse(body.path("occurredAt").asText()));
        assertEquals(event.documentId().toString(),body.path("documentId").asText());
        assertEquals(issuer.toString(),body.path("issuerId").asText());assertEquals("INVOICE",body.path("documentType").asText());
        assertFalse(new String(call.body(),StandardCharsets.UTF_8).contains("BUYER-REDACTION-SENTINEL"));
    }
    private static String path(UUID id){return "/api/v1/webhooks/"+id;}
    private static class ControlledClock extends Clock{
        private Instant now;ControlledClock(Instant now){this.now=now;}
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return Clock.fixed(now,zone);}
        @Override public Instant instant(){return now;}void advance(long seconds){now=now.plusSeconds(seconds);}
    }
    private static class Receiver implements AutoCloseable{
        record Call(byte[] body,String contentType,String event,String eventId,String attempt,String signature){}
        final List<Call> calls=new CopyOnWriteArrayList<>();
        final Queue<Integer> codes=new ConcurrentLinkedQueue<>();
        final HttpServer server;
        volatile int redirected;
        Receiver()throws Exception{
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/receive",exchange->{
                try(exchange){
                    var headers=exchange.getRequestHeaders();
                    calls.add(new Call(exchange.getRequestBody().readAllBytes(),headers.getFirst("Content-Type"),
                            headers.getFirst("X-Webhook-Event"),headers.getFirst("X-Webhook-Id"),headers.getFirst("X-Webhook-Attempt"),headers.getFirst("X-Webhook-Signature")));
                    Integer code=codes.poll();if(code==null)code=204;
                    if(code==302)exchange.getResponseHeaders().add("Location",url().replace("/receive","/unexpected"));
                    exchange.sendResponseHeaders(code,-1);
                }
            });
            server.createContext("/unexpected",exchange->{try(exchange){redirected++;exchange.sendResponseHeaders(204,-1);}});
            server.start();
        }
        String url(){return "http://127.0.0.1:"+server.getAddress().getPort()+"/receive";}
        @Override public void close(){server.stop(0);}
    }
}
