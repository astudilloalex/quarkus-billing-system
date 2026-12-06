package com.astudillo.billing.event;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.event.adapter.http.EventStreamPoller;
import com.astudillo.billing.event.application.DocumentEventRepository;
import com.astudillo.billing.event.domain.DocumentEvent;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.numbering.application.*;
import com.astudillo.billing.shared.application.TransactionRunner;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.*;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@Timeout(40)
class EventStreamResourceTest {
    @Inject TenantRegistry tenants;
    @Inject IssuerRepository issuers;
    @Inject LocationRepository locations;
    @Inject SequenceService sequences;
    @Inject AccessKeyGenerator keys;
    @Inject DocumentRepository documents;
    @Inject DocumentEventRepository events;
    @Inject TransactionRunner tx;
    @Inject EventStreamPoller poller;
    @Inject ObjectMapper json;

    private record Site(UUID tenant,UUID issuer,UUID point){}
    private Site a,b;
    private URI uri;

    @BeforeEach void setup()throws Throwable{
        a=site();b=site();
        int port=ConfigProvider.getConfig().getValue("quarkus.http.test-port",Integer.class);
        uri=URI.create("http://127.0.0.1:"+port+"/api/v1/events");
        awaitActive(0);
    }

    private Site site()throws Throwable{
        var site=new Site(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);UUID establishment=UUID.randomUUID();
        String ruc="01"+String.format(Locale.ROOT,"%08d",new SecureRandom().nextLong(100_000_000L))+"001";
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(site.tenant(),"Synthetic event tenant",true)));
        VertxContextSupport.subscribeAndAwait(()->issuers.insert(new Issuer(site.issuer(),site.tenant(),ruc,"Synthetic issuer",null,"Local",
                true,null,null,false,SriEnvironment.TEST,RecordStatus.ACTIVE,now,now)));
        VertxContextSupport.subscribeAndAwait(()->locations.insertEstablishment(new Establishment(establishment,site.tenant(),site.issuer(),
                "001","Local",RecordStatus.ACTIVE,now,now)));
        VertxContextSupport.subscribeAndAwait(()->locations.insertPoint(new EmissionPoint(site.point(),site.tenant(),establishment,
                "002",null,RecordStatus.ACTIVE,now,now)));
        return site;
    }

    @Test void tenantStreamsStartAtHeadAndSendExactDurableEventsWithIdleComments()throws Throwable{
        create(a,DocumentType.INVOICE); // must not be replayed by a new subscription
        create(b,DocumentType.INVOICE);
        String tokenA=token(a,"billing-reader"),tokenB=token(b,"billing-admin");
        try(var first=new Stream(uri,tokenA,null);var second=new Stream(uri,tokenB,null)){
            awaitActive(2);
            assertHeartbeat(first.next());assertHeartbeat(second.next());
            // Interleave events for both tenants, deliberately opposite order.
            var db=create(b,DocumentType.INVOICE);
            var da=create(a,DocumentType.INVOICE);
            assertEvent(first.nextEvent(),event(da));
            assertEvent(second.nextEvent(),event(db));
            assertHeartbeat(first.next());assertHeartbeat(second.next());
            var changed=VertxContextSupport.subscribeAndAwait(()->documents.transition(a.tenant(),da.identity().id(),da.version(),da.state(),
                    new TransitionCommand(TransitionCommand.Signal.CLAIM,null,null,List.of(),"fixture-worker","local",Instant.now())));
            assertEquals(DocumentRepository.Outcome.APPLIED,changed.outcome());
            assertEvent(first.nextEvent(),event(changed.document()));
            assertHeartbeat(second.next());
        }
        awaitActive(0);
    }

    @Test void resumeStrictlyAfterCursorAcrossBoundedPagesAndLateCommit()throws Throwable{
        String token=token(a,"billing-writer");DocumentEvent first;
        try(var stream=new Stream(uri,token,null)){
            awaitActive(1);
            first=event(create(a,DocumentType.INVOICE));assertEvent(stream.nextEvent(),first);
        }
        awaitActive(0);
        // Hold B's producing transaction after the event append. C uses a
        // different fiscal series, but the same per-tenant event head.
        var inserted=new CountDownLatch(1);var release=new CompletableFuture<Void>();
        FiscalDocument docB,docC;
        try(var executor=Executors.newFixedThreadPool(2)){
            var pendingB=executor.submit(()->onThread(()->tx.inTransaction(()->insert(a,DocumentType.INVOICE).chain(doc->
                    Uni.createFrom().<FiscalDocument>emitter(emitter->{
                        var context=Vertx.currentContext();inserted.countDown();
                        release.thenRun(()->context.runOnContext(ignored->emitter.complete(doc)));
                    })))));
            try{
                assertTrue(inserted.await(8,TimeUnit.SECONDS));
                var pendingC=executor.submit(()->onThread(()->tx.inTransaction(()->insert(a,DocumentType.CREDIT_NOTE))));
                assertThrows(TimeoutException.class,()->pendingC.get(300,TimeUnit.MILLISECONDS));
                assertEquals(first.position(),VertxContextSupport.subscribeAndAwait(()->events.head(a.tenant())));
                release.complete(null);docB=pendingB.get(10,TimeUnit.SECONDS);docC=pendingC.get(10,TimeUnit.SECONDS);
            }finally{release.complete(null);}
        }
        var second=event(docB);var third=event(docC);
        assertTrue(second.position()<third.position());
        var fourth=event(create(a,DocumentType.INVOICE));
        try(var resumed=new Stream(uri,token,first.id().toString())){
            awaitActive(1);
            assertEvent(resumed.nextEvent(),second);assertEvent(resumed.nextEvent(),third);
            assertEvent(resumed.nextEvent(),fourth); // page size two
            assertHeartbeat(resumed.next());
            var live=event(create(a,DocumentType.INVOICE));
            assertEvent(resumed.nextEvent(),live);
        }
        awaitActive(0);
    }

    @Test void rejectsBeforeHeadersAndClosesAtVerifiedTokenExpiry()throws Throwable{
        String token=token(a,"billing-reader");
        var foreign=event(create(b,DocumentType.INVOICE));
        assertProblem(uri,null,null,401,"UNAUTHENTICATED");
        assertProblem(URI.create(uri+"?token=ignored"),null,null,401,"UNAUTHENTICATED");
        assertProblem(uri,OidcTokens.token(a.tenant(),"none","valid"),null,403,"FORBIDDEN");
        for(String cursor:List.of(UUID.randomUUID().toString(),foreign.id().toString(),"not-a-uuid"))
            assertProblem(uri,token,cursor,409,"EVENT_CURSOR_UNAVAILABLE");
        awaitActive(0);
        String shortLived=OidcTokens.token(a.tenant(),"billing-reader","short-lived");
        try(var stream=new Stream(uri,shortLived,null)){
            awaitActive(1);
            assertHeartbeat(stream.next());
            long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            Frame next;
            do{
                assertTrue(System.nanoTime()<limit,"Stream must close at token expiry.");
                next=stream.next();
                if(next!=null)assertHeartbeat(next);
            }while(next!=null);
        }
        awaitActive(0);
    }

    private void assertProblem(URI address,String token,String cursor,int status,String code)throws Exception{
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).version(HttpClient.Version.HTTP_1_1).build()){
            var request=HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(5)).header("Accept","text/event-stream");
            if(token!=null)request.header("Authorization","Bearer "+token);
            if(cursor!=null)request.header("Last-Event-ID",cursor);
            var response=client.sendAsync(request.GET().build(),HttpResponse.BodyHandlers.ofInputStream()).get(5,TimeUnit.SECONDS);
            try(var body=response.body()){
                assertEquals(status,response.statusCode()); // fail immediately if a stream starts
                assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/problem+json"));
                var reader=Executors.newSingleThreadExecutor();
                try{
                    var value=reader.submit(()->body.readAllBytes()).get(3,TimeUnit.SECONDS);
                    assertEquals(code,json.readTree(value).path("code").asText());
                }finally{body.close();reader.shutdownNow();}
            }
        }
    }

    private FiscalDocument create(Site site,DocumentType type)throws Throwable{
        return VertxContextSupport.subscribeAndAwait(()->tx.inTransaction(()->insert(site,type)));
    }
    private Uni<FiscalDocument> insert(Site site,DocumentType type){
        return locations.resolvePoint(site.tenant(),site.point()).chain(resolved->
                sequences.allocate(site.tenant(),site.issuer(),site.point(),type,SriEnvironment.TEST).chain(allocation->{
                    var date=LocalDate.parse("2026-02-07");
                    var key=keys.generate(date,allocation.series(),allocation.number(),"01234567");
                    var identity=new DocumentIdentity(UUID.randomUUID(),allocation.series(),date,String.format(Locale.ROOT,"%09d",allocation.number()),
                            key.accessKey(),key.numericCode(),"1.1.0");
                    var snapshot=new FiscalSnapshot(FiscalSnapshot.IssuerSnapshot.from(resolved.orElseThrow()),
                            Map.of("buyer",Map.of("legalName","SYNTHETIC PRIVATE PARTY","identificationNumber","0100000000")));
                    return documents.insert(FiscalDocument.accepted(identity,snapshot,Instant.now().truncatedTo(ChronoUnit.MICROS)),
                            "fixture-writer","acceptance");
                }));
    }
    private DocumentEvent event(FiscalDocument doc)throws Throwable{
        UUID tenant=doc.identity().series().tenantId();
        var history=VertxContextSupport.subscribeAndAwait(()->documents.history(tenant,doc.identity().id()));
        UUID id=history.getLast().id();
        return VertxContextSupport.subscribeAndAwait(()->events.findEvent(tenant,id)).orElseThrow();
    }
    private void assertEvent(Frame frame,DocumentEvent expected)throws Exception{
        assertNotNull(frame);assertNull(frame.comment());assertEquals(expected.id().toString(),frame.id());
        assertEquals(expected.type(),frame.event());
        assertArrayEquals(expected.payload(),frame.data().getBytes(StandardCharsets.UTF_8));
        assertEquals(expected.id().toString(),json.readTree(frame.data()).path("eventId").asText());
        assertFalse(frame.data().contains("SYNTHETIC PRIVATE PARTY"));
    }
    private static void assertHeartbeat(Frame frame){
        assertNotNull(frame);assertEquals("heartbeat",frame.comment());
        assertNull(frame.id());assertNull(frame.event());assertNull(frame.data());
    }
    private static String token(Site site,String role){return OidcTokens.token(site.tenant(),role,"valid");}
    private void awaitActive(int count)throws InterruptedException{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
        while(poller.activeSubscriptions()!=count&&System.nanoTime()<limit)Thread.sleep(25);
        assertEquals(count,poller.activeSubscriptions(),"Subscription resources must be released.");
    }
    private static <T>T onThread(java.util.function.Supplier<Uni<T>> work)throws Exception{
        try{return VertxContextSupport.subscribeAndAwait(work);}
        catch(Throwable failure){throw failure instanceof Exception e?e:new RuntimeException(failure);}
    }

    private record Frame(String id,String event,String data,String comment){}
    /** Finite, actual HTTP streaming client. Closing the body cancels the subscription. */
    private static final class Stream implements AutoCloseable{
        private final HttpClient client;
        private final BufferedReader body;
        private final ExecutorService reader=Executors.newSingleThreadExecutor();
        Stream(URI uri,String token,String cursor)throws Exception{
            client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).version(HttpClient.Version.HTTP_1_1).build();
            var request=HttpRequest.newBuilder(uri).header("Accept","text/event-stream").header("Authorization","Bearer "+token)
                    .timeout(Duration.ofSeconds(6));
            if(cursor!=null)request.header("Last-Event-ID",cursor);
            var response=client.sendAsync(request.GET().build(),HttpResponse.BodyHandlers.ofInputStream()).get(6,TimeUnit.SECONDS);
            try{
                assertEquals(200,response.statusCode());
                assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream"));
                assertEquals("no-store",response.headers().firstValue("Cache-Control").orElse(""));
                body=new BufferedReader(new InputStreamReader(response.body(),StandardCharsets.UTF_8));
            }catch(Throwable invalid){response.body().close();client.shutdownNow();reader.shutdownNow();throw invalid;}
        }
        Frame next()throws Exception{
            var read=reader.submit(this::read);
            try{return read.get(4,TimeUnit.SECONDS);}
            catch(TimeoutException timeout){read.cancel(true);throw timeout;}
        }
        Frame nextEvent()throws Exception{
            long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            while(System.nanoTime()<limit){
                Frame frame=next();assertNotNull(frame,"Stream ended before the expected event.");
                if(frame.id()!=null)return frame;
                assertHeartbeat(frame);
            }
            throw new AssertionError("Expected event did not arrive.");
        }
        private Frame read()throws IOException{
            String id=null,event=null,comment=null;StringBuilder data=null;boolean any=false;
            for(String line;(line=body.readLine())!=null;){
                if(line.isEmpty()){
                    if(any)return new Frame(id,event,data==null?null:data.toString(),comment);
                    continue;
                }
                any=true;int colon=line.indexOf(':');
                String name=colon<0?line:line.substring(0,colon),value=colon<0?"":line.substring(colon+1);
                if(value.startsWith(" "))value=value.substring(1);
                switch(name){
                    case "id"->id=value;
                    case "event"->event=value;
                    case "data"->{if(data==null)data=new StringBuilder();else data.append('\n');data.append(value);}
                    case ""->comment=value;
                    default->{}
                }
            }
            return null;
        }
        @Override public void close()throws Exception{
            try{body.close();}finally{client.shutdownNow();reader.shutdownNow();}
        }
    }
}
