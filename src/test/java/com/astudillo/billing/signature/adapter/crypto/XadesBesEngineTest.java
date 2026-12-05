package com.astudillo.billing.signature.adapter.crypto;

import com.astudillo.billing.certificate.domain.SigningIdentity;
import com.astudillo.billing.signature.application.SigningFailure;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static com.astudillo.billing.signature.adapter.crypto.SigningFixtures.*;
import static com.astudillo.billing.signature.application.SigningFailure.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class XadesBesEngineTest {
    @TempDir static Path directory;
    static SigningIdentity a,b;
    static Instant instant;

    @BeforeAll static void fixtures()throws Exception {
        a=identity(create(directory,"A"));b=identity(create(directory,"B"));
        instant=a.certificate().getNotBefore().toInstant().plusSeconds(3600);
    }

    @Test void independentVerifierChecksThreeReferencesAndTamperedAmountFails()throws Exception {
        var engine=new XadesBesEngine(Clock.fixed(instant,ZoneOffset.UTC));
        var signedA=engine.sign(a,xml(TAX_A));
        var signedB=engine.sign(b,xml(TAX_B));
        assertEquals(fingerprint(a.certificate()),signedA.certificateFingerprint());
        assertEquals(fingerprint(b.certificate()),signedB.certificateFingerprint());
        assertNotEquals(signedA.certificateFingerprint(),signedB.certificateFingerprint());
        assertEquals(instant,signedA.signedAt());assertEquals(instant,signedB.signedAt());
        IndependentSignatureCheck.assertProfile(signedA.bytes(),a.certificate(),instant,key(TAX_A));
        IndependentSignatureCheck.assertProfile(signedB.bytes(),b.certificate(),instant,key(TAX_B));
        String altered=new String(signedA.bytes(),StandardCharsets.UTF_8).replace("<importeTotal>12.50</importeTotal>","<importeTotal>99.50</importeTotal>");
        assertFalse(IndependentSignatureCheck.verify(altered.getBytes(StandardCharsets.UTF_8),a.certificate()));
        assertFalse(IndependentSignatureCheck.verify(signedA.bytes(),b.certificate()));
    }

    @Test void concurrentSigningNeverSharesCredentialState()throws Exception {
        var engine=new XadesBesEngine(Clock.fixed(instant,ZoneOffset.UTC));
        try(var executor=Executors.newFixedThreadPool(4)) {
            var tasks=List.<Callable<Boolean>>of(
                    ()->check(engine,a,TAX_A),()->check(engine,b,TAX_B),
                    ()->check(engine,b,TAX_B),()->check(engine,a,TAX_A));
            for(var future:executor.invokeAll(tasks))assertTrue(future.get(20,TimeUnit.SECONDS));
        }
    }
    private static boolean check(XadesBesEngine engine,SigningIdentity identity,String tax)throws Exception {
        var result=engine.sign(identity,xml(tax));
        return fingerprint(identity.certificate()).equals(result.certificateFingerprint())&&
                IndependentSignatureCheck.verify(result.bytes(),identity.certificate());
    }

    @Test void invalidRootAndExpiredOrMismatchedCredentialsHaveTypedFailures() {
        var engine=new XadesBesEngine(Clock.fixed(instant,ZoneOffset.UTC));
        byte[] invalid="<factura/>".getBytes(StandardCharsets.UTF_8);
        assertEquals(INVALID_XML,assertThrows(SigningFailure.class,()->engine.sign(a,invalid)).kind());
        var mismatch=new SigningIdentity(a.certificateId(),a.privateKey(),b.certificate());
        assertEquals(CREDENTIAL_UNAVAILABLE,assertThrows(SigningFailure.class,()->engine.sign(mismatch,xml(TAX_A))).kind());
        var expired=new XadesBesEngine(Clock.fixed(a.certificate().getNotAfter().toInstant().plusSeconds(1),ZoneOffset.UTC));
        assertEquals(CREDENTIAL_UNAVAILABLE,assertThrows(SigningFailure.class,()->expired.sign(a,xml(TAX_A))).kind());
    }
}
