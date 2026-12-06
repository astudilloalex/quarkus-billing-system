package com.astudillo.billing.numbering.adapter.http;

import com.astudillo.billing.numbering.application.SequenceService;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.*;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class SequenceResourceTest {
    @Inject TenantRegistry tenants;
    @Inject SequenceService sequences;
    record Fixture(UUID tenant,UUID issuer,UUID point,String admin) {}
    Fixture a,b;

    @BeforeEach
    void setup() throws Throwable {
        // Random synthetic RUC prevents physical-series collisions between test cases; both tenants share this one.
        String tax="01"+String.format(Locale.ROOT,"%011d",new java.security.SecureRandom().nextLong(100_000_000_000L));
        a=fixture(tax); b=fixture(tax);
    }

    Fixture fixture(String tax) throws Throwable {
        UUID tenant=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(tenant,"Sequence fixture",true)));
        String token=OidcTokens.token(tenant,"billing-admin","valid");
        String issuer=given().auth().oauth2(token).contentType("application/json")
            .body("{\"taxId\":\""+tax+"\",\"legalName\":\"Synthetic\",\"headOfficeAddress\":\"Cuenca\"}")
            .post("/api/v1/issuers").then().statusCode(201).extract().path("id");
        String est=given().auth().oauth2(token).contentType("application/json").body("{\"code\":\"001\",\"address\":\"Cuenca\"}")
            .post("/api/v1/issuers/"+issuer+"/establishments").then().statusCode(201).extract().path("id");
        String point=given().auth().oauth2(token).contentType("application/json").body("{\"code\":\"002\"}")
            .post("/api/v1/establishments/"+est+"/emission-points").then().statusCode(201).extract().path("id");
        return new Fixture(tenant,UUID.fromString(issuer),UUID.fromString(point),token);
    }

    String path(Fixture f,DocumentType type) {return "/api/v1/emission-points/"+f.point()+"/sequences/"+type.name();}
    int allocate(Fixture f,DocumentType type,SriEnvironment env) throws Throwable {
        return VertxContextSupport.subscribeAndAwait(() -> Panache.withTransaction(() ->
            sequences.allocate(f.tenant(),f.issuer(),f.point(),type,env))).number();
    }
    int allocateTask(Fixture f,DocumentType type,SriEnvironment env) throws Exception {
        try {return allocate(f,type,env);} catch (Throwable e) {throw (e instanceof Exception ex)?ex:new RuntimeException(e);}
    }
    void assertLast(Fixture f,DocumentType type,SriEnvironment env,int last) {
        given().auth().oauth2(f.admin()).queryParam("environment",env.name()).get(path(f,type))
            .then().statusCode(200).body("lastUsed",equalTo(last));
    }
    io.restassured.response.ValidatableResponse cutover(Fixture f,DocumentType type,SriEnvironment env,String json) {
        return given().auth().oauth2(f.admin()).queryParam("environment",env.name()).contentType("application/json")
            .body(json).put(path(f,type)).then();
    }

    @Test
    void parallelRollbackAndIndependentSeries() throws Throwable {
        assertLast(a,DocumentType.INVOICE,SriEnvironment.TEST,0);
        assertThrows(IllegalStateException.class, () -> VertxContextSupport.subscribeAndAwait(() ->
                sequences.allocate(a.tenant(),a.issuer(),a.point(),DocumentType.INVOICE,SriEnvironment.TEST)));
        assertLast(a,DocumentType.INVOICE,SriEnvironment.TEST,0);
        try(var executor=Executors.newFixedThreadPool(2)) {
            Future<Integer> one=executor.submit(() -> allocateTask(a,DocumentType.INVOICE,SriEnvironment.TEST));
            Future<Integer> two=executor.submit(() -> allocateTask(a,DocumentType.INVOICE,SriEnvironment.TEST));
            assertEquals(Set.of(1,2),Set.of(one.get(20,TimeUnit.SECONDS),two.get(20,TimeUnit.SECONDS)));
        }
        assertLast(a,DocumentType.INVOICE,SriEnvironment.TEST,2);
        assertEquals(1,allocate(a,DocumentType.INVOICE,SriEnvironment.PRODUCTION));
        assertEquals(1,allocate(a,DocumentType.CREDIT_NOTE,SriEnvironment.TEST));
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(() -> Panache.withTransaction(() ->
            sequences.allocate(a.tenant(),a.issuer(),a.point(),DocumentType.INVOICE,SriEnvironment.TEST)
                .chain(n -> {assertEquals(3,n.number());return Uni.createFrom().failure(new IllegalStateException("Rollback fixture"));}))));
        assertLast(a,DocumentType.INVOICE,SriEnvironment.TEST,2);
        assertEquals(3,allocate(a,DocumentType.INVOICE,SriEnvironment.TEST));
    }

    @Test
    void parallelInitializationWithBothUniqueConstraintsUsesOneMonotonicRow() throws Throwable {
        // Every series starts absent. The physical and logical unique indexes
        // both arbitrate concurrent speculative inserts of the same series.
        final int workers=12;
        try(var executor=Executors.newFixedThreadPool(workers)){
            for(var type:List.of(DocumentType.INVOICE,DocumentType.CREDIT_NOTE,DocumentType.DEBIT_NOTE)){
                for(var environment:SriEnvironment.values()){
                    var ready=new CountDownLatch(workers);var start=new CountDownLatch(1);
                    var futures=new ArrayList<Future<Integer>>();
                    for(int i=0;i<workers;i++)futures.add(executor.submit(()->{
                        ready.countDown();start.await();return allocateTask(a,type,environment);
                    }));
                    assertTrue(ready.await(10,TimeUnit.SECONDS));start.countDown();
                    var values=new TreeSet<Integer>();
                    for(var future:futures)assertTrue(values.add(future.get(30,TimeUnit.SECONDS)),"Duplicate sequence.");
                    assertEquals(java.util.stream.IntStream.rangeClosed(1,workers).boxed().toList(),List.copyOf(values));
                    assertLast(a,type,environment,workers);
                }
            }
        }
    }

    @Test
    void concurrentInitialCutoverAndAllocationHaveOneForwardOnlyOrder() throws Throwable {
        try(var executor=Executors.newFixedThreadPool(2)){
            var start=new CountDownLatch(1);
            var allocate=executor.submit(()->{start.await();return allocateTask(a,DocumentType.INVOICE,SriEnvironment.TEST);});
            var initialize=executor.submit(()->{start.await();return cutover(a,DocumentType.INVOICE,SriEnvironment.TEST,
                    "{\"lastUsed\":125}").statusCode(200).extract().jsonPath().getInt("lastUsed");});
            start.countDown();
            int assigned=allocate.get(30,TimeUnit.SECONDS);
            assertEquals(125,initialize.get(30,TimeUnit.SECONDS));
            assertTrue(assigned==1||assigned==126);
            assertLast(a,DocumentType.INVOICE,SriEnvironment.TEST,assigned==1?125:126);
        }
    }

    @Test
    void cutoverRangeAndForeignAccess() throws Throwable {
        cutover(a,DocumentType.INVOICE,SriEnvironment.TEST,"{\"lastUsed\":125}").statusCode(200).body("lastUsed",equalTo(125));
        cutover(a,DocumentType.INVOICE,SriEnvironment.TEST,"{\"lastUsed\":125}").statusCode(200);
        cutover(a,DocumentType.INVOICE,SriEnvironment.TEST,"{\"lastUsed\":124}").statusCode(409).body("code",equalTo("SEQUENCE_DECREASE"));
        assertEquals(126,allocate(a,DocumentType.INVOICE,SriEnvironment.TEST));
        cutover(a,DocumentType.INVOICE,SriEnvironment.TEST,"{\"lastUsed\":999999999}").statusCode(200);
        var exhausted=assertThrows(UseCaseFailure.class,()->allocate(a,DocumentType.INVOICE,SriEnvironment.TEST));
        assertEquals("SEQUENCE_EXHAUSTED",exhausted.code());
        for(String invalid:List.of("{\"lastUsed\":1000000000}","{\"lastUsed\":-1}","{\"lastUsed\":1.5}","{\"lastUsed\":\"1\"}"))
            cutover(a,DocumentType.INVOICE,SriEnvironment.TEST,invalid).statusCode(422);
        cutover(a,DocumentType.INVOICE,SriEnvironment.TEST,"{").statusCode(400);
        given().auth().oauth2(b.admin()).queryParam("environment","TEST").get(path(a,DocumentType.INVOICE)).then().statusCode(404);
        cutover(b,DocumentType.INVOICE,SriEnvironment.TEST,"{\"lastUsed\":1}").statusCode(409).body("code",equalTo("SERIES_UNAVAILABLE"));
    }

    @Test
    void twoTenantsCompeteForOnePhysicalSeries() throws Throwable {
        try(var executor=Executors.newFixedThreadPool(2)) {
            Future<String> one=executor.submit(() -> attempt(a));
            Future<String> two=executor.submit(() -> attempt(b));
            assertEquals(Set.of("1","SERIES_UNAVAILABLE"),Set.of(one.get(20,TimeUnit.SECONDS),two.get(20,TimeUnit.SECONDS)));
        }
    }

    @Test
    void concurrentHttpCutoverCannotAssignOnePhysicalSeriesTwice() throws Exception {
        try(var executor=Executors.newFixedThreadPool(2)) {
            Future<String> one=executor.submit(() -> initialize(a));
            Future<String> two=executor.submit(() -> initialize(b));
            assertEquals(Set.of("200","SERIES_UNAVAILABLE"),Set.of(one.get(20,TimeUnit.SECONDS),two.get(20,TimeUnit.SECONDS)));
        }
    }

    String initialize(Fixture f) {
        var response=cutover(f,DocumentType.DEBIT_NOTE,SriEnvironment.TEST,"{\"lastUsed\":125}").extract();
        if(response.statusCode()==200) return "200";
        assertEquals(409,response.statusCode());
        assertEquals("The fiscal series is unavailable.",response.path("detail"));
        return response.path("code");
    }

    String attempt(Fixture f) throws Exception {
        try {return Integer.toString(allocateTask(f,DocumentType.WITHHOLDING_CERTIFICATE,SriEnvironment.TEST));}
        catch (UseCaseFailure e) {assertEquals(UseCaseFailure.Kind.CONFLICT,e.kind());return e.code();}
    }
}
