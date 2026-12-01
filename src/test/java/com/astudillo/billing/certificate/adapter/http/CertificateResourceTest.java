package com.astudillo.billing.certificate.adapter.http;

import com.astudillo.billing.certificate.adapter.crypto.Pkcs12Inspector;
import com.astudillo.billing.certificate.application.CertificateRepository;
import com.astudillo.billing.certificate.application.CertificateProtector;
import com.astudillo.billing.certificate.application.ProtectedCertificate;
import com.astudillo.billing.certificate.application.CertificateService;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.security.KeyStore;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class CertificateResourceTest {
    private static final String PASSWORD = "disposable-p12-fixture-pass";
    @TempDir static Path temporary;
    static Path aFile,bFile,ambiguous,certificateOnly;
    static final java.util.concurrent.ConcurrentLinkedQueue<String> logMessages=new java.util.concurrent.ConcurrentLinkedQueue<>();
    static final java.util.logging.Handler logCapture=new java.util.logging.Handler() {
        @Override public void publish(java.util.logging.LogRecord record) {
            if (record!=null && logMessages.size()<10000) logMessages.add(record.getMessage()+" "+Arrays.toString(record.getParameters()));
        }
        @Override public void flush() {}
        @Override public void close() {}
    };
    @Inject TenantRegistry tenants;
    @Inject CertificateService certificates;
    @Inject CertificateRepository repository;
    @Inject CertificateProtector protector;
    UUID tenant, otherTenant, issuer;
    String admin, other, reader, path;

    @BeforeAll
    static void generateTemporaryCertificates() throws Exception {
        java.util.logging.Logger.getLogger("").addHandler(logCapture);
        aFile=temporary.resolve("a.p12"); bFile=temporary.resolve("b.p12");
        keytool(aFile,"a","CN=Synthetic A"); keytool(bFile,"b","CN=Synthetic B");
        ambiguous=temporary.resolve("ambiguous.p12"); Files.copy(aFile,ambiguous); keytool(ambiguous,"b","CN=Synthetic extra");
        var signer=Pkcs12Inspector.parse(UUID.randomUUID(),Files.readAllBytes(aFile),PASSWORD.toCharArray(),Clock.systemUTC());
        var store=KeyStore.getInstance("PKCS12"); store.load(null,PASSWORD.toCharArray());
        store.setCertificateEntry("leaf",signer.certificate());
        certificateOnly=temporary.resolve("leaf-only.p12");
        try(var out=Files.newOutputStream(certificateOnly)){store.store(out,PASSWORD.toCharArray());}
    }

    @AfterAll
    static void checkCapturedLogs() throws Exception {
        java.util.logging.Logger.getLogger("").removeHandler(logCapture);
        String materialA=Base64.getEncoder().encodeToString(Files.readAllBytes(aFile));
        String materialB=Base64.getEncoder().encodeToString(Files.readAllBytes(bFile));
        for(String log:logMessages) {
            assertFalse(log.contains(PASSWORD));
            assertFalse(log.contains(materialA));
            assertFalse(log.contains(materialB));
        }
        logMessages.clear();
    }

    private static void keytool(Path file,String alias,String subject) throws Exception {
        var command=List.of(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),
            "-genkeypair","-alias",alias,"-keyalg","RSA","-keysize","2048","-dname",subject,
            "-validity","365","-storetype","PKCS12","-keystore",file.toString(),"-storepass",PASSWORD,
            "-keypass",PASSWORD,"-noprompt");
        var process=new ProcessBuilder(command).redirectErrorStream(true).start();
        if(!process.waitFor(30,TimeUnit.SECONDS)){ process.destroyForcibly(); fail("keytool timed out"); }
        assertEquals(0,process.exitValue(),"keytool failed creating disposable fixture");
    }

    @BeforeEach
    void setup() throws Throwable {
        tenant=UUID.randomUUID(); otherTenant=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(tenant,"Certificate A",true)));
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(otherTenant,"Certificate B",true)));
        admin=OidcTokens.token(tenant,"billing-admin","valid");
        other=OidcTokens.token(otherTenant,"billing-admin","valid");
        reader=OidcTokens.token(tenant,"billing-reader","valid");
        issuer=UUID.fromString(given().auth().oauth2(admin).contentType("application/json")
            .body("{\"taxId\":\"0190000000001\",\"legalName\":\"Synthetic issuer\",\"headOfficeAddress\":\"Cuenca\"}")
            .post("/api/v1/issuers").then().statusCode(201).extract().path("id"));
        path="/api/v1/issuers/"+issuer+"/certificates";
    }

    private ValidatableResponse upload(Path file,String password) {
        return given().auth().oauth2(admin).multiPart("file",file.toFile()).multiPart("password",password).post(path).then();
    }

    @Test
    void rotateAndProtectOriginalMaterial() throws Throwable {
        var created=upload(aFile,PASSWORD).statusCode(201).body("active",equalTo(true),"issuerId",equalTo(issuer.toString()),
                "sha256Fingerprint",matchesPattern("[a-f0-9]{64}"),"subject",containsString("Synthetic A"))
                .body(not(containsString(PASSWORD))).extract();
        String first=created.path("id"), firstUrl=created.header("Location");
        var storedA=VertxContextSupport.subscribeAndAwait(() -> repository.active(tenant,issuer)).orElseThrow();
        assertFalse(containsBytes(storedA.ciphertext(),Files.readAllBytes(aFile)));
        assertFalse(containsBytes(storedA.ciphertext(),PASSWORD.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertFalse(containsBytes(storedA.ciphertext(),PASSWORD.getBytes(java.nio.charset.StandardCharsets.UTF_16BE)));
        assertEquals(12,storedA.nonce().length);
        upload(bFile,"wrong-disposable-password").statusCode(422).body("code",equalTo("CERTIFICATE_UNREADABLE"));
        assertEquals(first,VertxContextSupport.subscribeAndAwait(() -> certificates.activeIdentity(tenant,issuer))
                .orElseThrow().certificateId().toString());
        var second=upload(bFile,PASSWORD).statusCode(201).body("active",equalTo(true),"subject",containsString("Synthetic B")).extract();
        String secondId=second.path("id"), secondUrl=second.header("Location");
        var storedB=VertxContextSupport.subscribeAndAwait(() -> repository.active(tenant,issuer)).orElseThrow();
        assertFalse(Arrays.equals(storedA.nonce(),storedB.nonce()));
        assertFalse(containsBytes(storedB.ciphertext(),Files.readAllBytes(bFile)));
        byte[] tampered=storedB.ciphertext(); tampered[0]^=1;
        assertThrows(UseCaseFailure.class,() -> VertxContextSupport.subscribeAndAwait(() ->
                protector.unlock(new ProtectedCertificate(tenant, storedB.metadata(),storedB.nonce(),tampered))));
        assertThrows(UseCaseFailure.class,() -> VertxContextSupport.subscribeAndAwait(() ->
                protector.unlock(new ProtectedCertificate(otherTenant,storedB.metadata(),storedB.nonce(),storedB.ciphertext()))));
        assertNotEquals(created.path("sha256Fingerprint").toString(),second.path("sha256Fingerprint").toString());
        given().auth().oauth2(admin).get(path).then().statusCode(200).body("size()",equalTo(2),"findAll{it.active}.id",contains(secondId));
        given().auth().oauth2(admin).get(firstUrl).then().statusCode(200).body("id",equalTo(first),"active",equalTo(false));
        given().auth().oauth2(admin).get(secondUrl).then().statusCode(200).body("active",equalTo(true));
        assertEquals(secondId,VertxContextSupport.subscribeAndAwait(() -> certificates.activeIdentity(tenant,issuer))
            .orElseThrow().certificateId().toString());
        given().auth().oauth2(other).get(path).then().statusCode(404);
        given().auth().oauth2(other).get(secondUrl).then().statusCode(404);
        given().auth().oauth2(other).delete(secondUrl).then().statusCode(404);
        given().auth().oauth2(reader).get(path).then().statusCode(403);
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> certificates.activeIdentity(otherTenant,issuer)).isEmpty());
        given().auth().oauth2(admin).delete(secondUrl).then().statusCode(204);
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> certificates.activeIdentity(tenant,issuer)).isEmpty());
        given().auth().oauth2(admin).get(secondUrl).then().statusCode(200).body("active",equalTo(false));
    }

    @Test
    void rejectsUnusableAndOversizeBeforeReplacement() throws Exception {
        upload(certificateOnly,PASSWORD).statusCode(422).body("code",equalTo("SIGNER_UNUSABLE"));
        upload(ambiguous,PASSWORD).statusCode(422).body("code",equalTo("SIGNER_UNUSABLE"));
        given().auth().oauth2(admin).multiPart("file","large.p12",new byte[1_048_577],"application/x-pkcs12")
                .multiPart("password",PASSWORD).post(path).then().statusCode(413);
        given().auth().oauth2(admin).multiPart("password",PASSWORD).post(path).then().statusCode(400);
        var raw=Files.readAllBytes(aFile);
        var valid=Pkcs12Inspector.parse(UUID.randomUUID(),raw,PASSWORD.toCharArray(),Clock.systemUTC());
        for (Instant point:List.of(valid.certificate().getNotBefore().toInstant().minusSeconds(1),
                valid.certificate().getNotAfter().toInstant().plusSeconds(1))) {
            var failure=assertThrows(UseCaseFailure.class,() -> Pkcs12Inspector.parse(UUID.randomUUID(),raw,
                    PASSWORD.toCharArray(),Clock.fixed(point,ZoneOffset.UTC)));
            assertEquals("SIGNER_UNUSABLE",failure.code());
        }
    }

    @Test
    void concurrentReplacementSerializesAndRetainsBothVersions() throws Throwable {
        try(var executor=Executors.newFixedThreadPool(2)) {
            Future<Integer> first=executor.submit(() -> upload(aFile,PASSWORD).extract().statusCode());
            Future<Integer> second=executor.submit(() -> upload(bFile,PASSWORD).extract().statusCode());
            assertEquals(201,first.get(20,TimeUnit.SECONDS)); assertEquals(201,second.get(20,TimeUnit.SECONDS));
        }
        var metadata=VertxContextSupport.subscribeAndAwait(() -> repository.list(tenant,issuer));
        assertEquals(2,metadata.size()); assertEquals(1,metadata.stream().filter(m -> m.active()).count());
    }

    private static boolean containsBytes(byte[] haystack,byte[] needle) {
        outer: for(int i=0;i<=haystack.length-needle.length;i++) {
            for(int j=0;j<needle.length;j++) if(haystack[i+j]!=needle[j]) continue outer;
            return true;
        }
        return false;
    }
}
