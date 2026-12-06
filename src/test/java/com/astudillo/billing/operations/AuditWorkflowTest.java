package com.astudillo.billing.operations;

import com.astudillo.billing.audit.domain.AuditEvent.Action;
import com.astudillo.billing.issuer.application.IssuerService;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.tenant.application.*;
import com.astudillo.billing.tenant.domain.Tenant;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class AuditWorkflowTest {
    @TempDir static Path dir;
    static Path archive;
    static final String PASSWORD="synthetic-audit-certificate";
    @Inject TenantRegistry tenants;
    @Inject IssuerService issuers;
    @Inject TransactionRunner tx;
    UUID a,b;String admin,foreign;
    @BeforeAll static void keytool()throws Exception{
        archive=dir.resolve("audit.p12");
        var command=List.of(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-alias","local",
                "-keyalg","RSA","-keysize","2048","-dname","CN=Synthetic audit","-validity","365","-storetype","PKCS12",
                "-keystore",archive.toString(),"-storepass",PASSWORD,"-keypass",PASSWORD,"-noprompt");
        var process=new ProcessBuilder(command).redirectErrorStream(true).start();
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();fail("Local keytool timed out.");}
        assertEquals(0,process.exitValue());
    }
    @BeforeEach void setup()throws Throwable{
        a=UUID.randomUUID();b=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(a,"Synthetic audit",true)));
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(b,"Foreign",true)));
        admin=OidcTokens.token(a,"billing-admin","valid");foreign=OidcTokens.token(b,"billing-admin","valid");
    }
    @Test void committedChangesOnlyExactFiltersReplayRollbackAndTenantIsolation()throws Throwable{
        UUID correlation=UUID.randomUUID();var id=createIssuer(correlation);
        String path="/api/v1/issuers/"+id;
        var change=Map.of("legalName","ISSUER-REDACTION-SENTINEL");
        String patchCorrelation=UUID.randomUUID().toString();
        given().auth().oauth2(admin).contentType("application/json").header("X-Correlation-Id",patchCorrelation)
                .body(change).patch(path).then().statusCode(200).header("X-Correlation-Id",equalTo(patchCorrelation));
        given().auth().oauth2(admin).contentType("application/json").body(change).patch(path).then().statusCode(200);
        given().auth().oauth2(admin).contentType("application/json").body(Map.of("taxId","0190000000001","legalName","Other name",
                "headOfficeAddress","Cuenca","environment","TEST")).post("/api/v1/issuers").then().statusCode(409);

        var caller=new CallerContext(a,"rollback-actor",Set.of("billing-admin"));
        var rolled=new IssuerService.Patch(Change.supplied("Rolled back"),Change.absent(),Change.absent(),Change.absent(),
                Change.absent(),Change.absent(),Change.absent(),Change.absent(),Change.absent(),Change.absent());
        assertThrows(IllegalStateException.class,()->VertxContextSupport.subscribeAndAwait(()->tx.inTransaction(()->
                issuers.patch(caller,id,rolled).chain(value->Uni.createFrom().failure(new IllegalStateException("rollback fixture"))))));
        given().auth().oauth2(admin).get(path).then().statusCode(200).body("legalName",equalTo("ISSUER-REDACTION-SENTINEL"));

        var response=given().auth().oauth2(admin).queryParam("resourceType","ISSUER").queryParam("resourceId",id)
                .queryParam("limit",1).get("/api/v1/audit-events").then().statusCode(200)
                .body("items.size()",equalTo(1)).body("items[0].actor",equalTo("local-fixture-user"))
                .body("items[0].action",equalTo("ISSUER_UPDATED")).body("items[0].correlationId",equalTo(patchCorrelation)).extract().response();
        assertFalse(response.asString().contains("ISSUER-REDACTION-SENTINEL"));
        String cursor=response.jsonPath().getString("nextCursor");assertNotNull(cursor);
        given().auth().oauth2(admin).queryParam("resourceType","ISSUER").queryParam("resourceId",id).queryParam("limit",1)
                .queryParam("cursor",cursor).get("/api/v1/audit-events").then().statusCode(200).body("items.size()",equalTo(1))
                .body("items[0].action",equalTo("ISSUER_CREATED")).body("items[0].correlationId",equalTo(correlation.toString()))
                .body("nextCursor",nullValue());
        given().auth().oauth2(admin).queryParam("action","ISSUER_UPDATED").queryParam("from","2000-01-01T00:00:00Z")
                .queryParam("to",Instant.now().plusSeconds(5).toString()).get("/api/v1/audit-events").then().statusCode(200).body("items.size()",equalTo(1));
        given().auth().oauth2(admin).queryParam("from","2026-01-02T00:00:00-05:00").get("/api/v1/audit-events").then().statusCode(422);
        given().auth().oauth2(admin).queryParam("cursor","invalid").get("/api/v1/audit-events").then().statusCode(422);
        given().auth().oauth2(foreign).get("/api/v1/audit-events").then().statusCode(200).body("items.size()",equalTo(0));
        for(String role:List.of("billing-reader","billing-writer"))
            given().auth().oauth2(OidcTokens.token(a,role,"valid")).get("/api/v1/audit-events").then().statusCode(403);
    }
    @Test void actualCertificateAndWebhookConfigurationAuditOmitsSecretsAndNoOpChanges()throws Throwable{
        UUID issuer=createIssuer(UUID.randomUUID());String url="/api/v1/issuers/"+issuer+"/certificates";
        var first=upload(url);var second=upload(url);
        given().auth().oauth2(admin).delete(url+"/"+second).then().statusCode(204);
        given().auth().oauth2(admin).delete(url+"/"+second).then().statusCode(204);
        given().auth().oauth2(admin).multiPart("file",archive.toFile(),"application/x-pkcs12").multiPart("password","wrong")
                .post(url).then().statusCode(422);
        assertEquals(2,count(Action.CERTIFICATE_ACTIVATED));assertEquals(2,count(Action.CERTIFICATE_DEACTIVATED));
        given().auth().oauth2(admin).queryParam("resourceType","CERTIFICATE").queryParam("resourceId",first)
                .get("/api/v1/audit-events").then().statusCode(200).body("items.size()",equalTo(2));

        var sub=given().auth().oauth2(admin).contentType("application/json").body(Map.of("name","Synthetic webhook",
                "url","http://127.0.0.1:1/local-audit-only","eventTypes",List.of("document.authorized"),"issuerId",issuer))
                .post("/api/v1/webhooks").then().statusCode(201).extract().response();
        String secret=sub.jsonPath().getString("secret"),id=sub.jsonPath().getString("id");
        String webhook="/api/v1/webhooks/"+id;
        given().auth().oauth2(admin).contentType("application/json").body(Map.of("enabled",true)).patch(webhook).then().statusCode(200);
        String rotated=given().auth().oauth2(admin).post(webhook+"/rotate-secret").then().statusCode(200).extract().jsonPath().getString("secret");
        given().auth().oauth2(admin).delete(webhook).then().statusCode(204);
        given().auth().oauth2(admin).delete(webhook).then().statusCode(204);
        assertEquals(1,count(Action.WEBHOOK_CREATED));assertEquals(1,count(Action.WEBHOOK_SECRET_ROTATED));
        assertEquals(1,count(Action.WEBHOOK_DISABLED));assertEquals(0,count(Action.WEBHOOK_UPDATED));
        String audit=given().auth().oauth2(admin).queryParam("limit",100).get("/api/v1/audit-events").then().statusCode(200).extract().asString();
        for(String sentinel:List.of(secret,rotated,PASSWORD,"local-audit-only","Synthetic audit","sha256Fingerprint","ciphertext","token"))
            assertFalse(audit.contains(sentinel),()->"Audit contained a forbidden field or synthetic sentinel.");
    }
    private UUID createIssuer(UUID correlation){
        return UUID.fromString(given().auth().oauth2(admin).contentType("application/json").header("X-Correlation-Id",correlation.toString())
                .body(Map.of("taxId","0190000000001","legalName","Synthetic issuer","headOfficeAddress","Cuenca","environment","TEST"))
                .post("/api/v1/issuers").then().statusCode(201).header("X-Correlation-Id",equalTo(correlation.toString())).extract().jsonPath().getString("id"));
    }
    private String upload(String url){
        return given().auth().oauth2(admin).multiPart("file",archive.toFile(),"application/x-pkcs12").multiPart("password",PASSWORD)
                .post(url).then().statusCode(201).extract().jsonPath().getString("id");
    }
    private int count(Action action){
        return given().auth().oauth2(admin).queryParam("action",action.name()).get("/api/v1/audit-events").then().statusCode(200)
                .extract().jsonPath().getList("items").size();
    }
}
