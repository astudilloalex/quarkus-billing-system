package com.astudillo.billing.signature.adapter.crypto;

import com.astudillo.billing.certificate.application.*;
import com.astudillo.billing.certificate.domain.CertificateMetadata;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.signature.application.*;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import com.astudillo.billing.xml.application.FiscalXml;
import java.nio.charset.StandardCharsets;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import jakarta.inject.Inject;
import java.nio.file.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static com.astudillo.billing.signature.adapter.crypto.SigningFixtures.*;
import static com.astudillo.billing.signature.application.SigningFailure.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class SigningAdapterTest {
    @TempDir static Path directory;
    static Path fileA,fileB;

    @Inject TenantRegistry tenants;
    @Inject IssuerRepository issuers;
    @Inject CertificateRepository certificates;
    @Inject CertificateProtector protector;
    @Inject FiscalSigner signer;
    @Inject FiscalXml fiscalXml;

    @BeforeAll static void fixtures()throws Exception{
        fileA=create(directory,"issuer-A");fileB=create(directory,"issuer-B");
    }

    @Test void selectedVersionIsScopedAndParallelSigningUsesEachIssuersCredential()throws Throwable{
        UUID tenantA=UUID.randomUUID(),tenantB=UUID.randomUUID(),issuerA=UUID.randomUUID(),issuerB=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(tenantA,"Signing fixture A",true)));
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(tenantB,"Signing fixture B",true)));
        addIssuer(tenantA,issuerA,TAX_A);addIssuer(tenantB,issuerB,TAX_B);
        var a=store(tenantA,issuerA,fileA);var b=store(tenantB,issuerB,fileB);
        var identityA=identity(fileA);var identityB=identity(fileB);
        for(String tax:List.of(TAX_A,TAX_B))
            assertEquals(FiscalXml.Validation.FULL_SCHEMA,VertxContextSupport.subscribeAndAwait(()->
                    fiscalXml.validate(DocumentType.INVOICE,"1.1.0",xml(tax),FiscalXml.Stage.UNSIGNED)));
        try(var executor=Executors.newFixedThreadPool(2)){
            var futureA=executor.submit(()->signNow(tenantA,issuerA,a.id(),TAX_A));
            var futureB=executor.submit(()->signNow(tenantB,issuerB,b.id(),TAX_B));
            var resultA=futureA.get(20,TimeUnit.SECONDS);var resultB=futureB.get(20,TimeUnit.SECONDS);
            assertEquals(a.sha256Fingerprint(),resultA.certificateFingerprint());
            assertEquals(b.sha256Fingerprint(),resultB.certificateFingerprint());
            assertNotEquals(resultA.certificateFingerprint(),resultB.certificateFingerprint());
            IndependentSignatureCheck.assertProfile(resultA.bytes(),identityA.certificate(),resultA.signedAt(),key(TAX_A));
            IndependentSignatureCheck.assertProfile(resultB.bytes(),identityB.certificate(),resultB.signedAt(),key(TAX_B));
            for(var result:List.of(resultA,resultB))
                assertEquals(FiscalXml.Validation.FULL_SCHEMA,VertxContextSupport.subscribeAndAwait(()->
                        fiscalXml.validate(DocumentType.INVOICE,"1.1.0",result.bytes(),FiscalXml.Stage.SIGNED)));
        }
        // The actual production signer preserves the signed fiscal root for
        // each complete baseline fixture; validate with the unchanged XSDs.
        for(var type:DocumentType.values()){
            String name=switch(type){case INVOICE->"invoice";case PURCHASE_SETTLEMENT->"purchase-settlement";case CREDIT_NOTE->"credit-note";case DEBIT_NOTE->"debit-note";
                case DISPATCH_GUIDE->"dispatch-guide";case WITHHOLDING_CERTIFICATE->"withholding";};
            String version=switch(type){case INVOICE,PURCHASE_SETTLEMENT,CREDIT_NOTE,DISPATCH_GUIDE->"1.1.0";case DEBIT_NOTE->"1.0.0";case WITHHOLDING_CERTIFICATE->"2.0.0";};
            byte[] fixture;
            try(var source=getClass().getClassLoader().getResourceAsStream("sri/verified-fixtures/"+name+".xml")){
                assertNotNull(source);fixture=source.readAllBytes();
            }
            assertEquals(FiscalXml.Validation.FULL_SCHEMA,VertxContextSupport.subscribeAndAwait(()->
                    fiscalXml.validate(type,version,fixture,FiscalXml.Stage.UNSIGNED)));
            var signed=VertxContextSupport.subscribeAndAwait(()->signer.sign(tenantA,issuerA,a.id(),fixture));
            assertEquals(FiscalXml.Validation.FULL_SCHEMA,VertxContextSupport.subscribeAndAwait(()->
                    fiscalXml.validate(type,version,signed.bytes(),FiscalXml.Stage.SIGNED)));
            var matcher=java.util.regex.Pattern.compile("<claveAcceso>([0-9]{49})</claveAcceso>").matcher(new String(fixture,StandardCharsets.UTF_8));
            assertTrue(matcher.find());
            String root=switch(type){case INVOICE->"factura";case PURCHASE_SETTLEMENT->"liquidacionCompra";case CREDIT_NOTE->"notaCredito";case DEBIT_NOTE->"notaDebito";
                case DISPATCH_GUIDE->"guiaRemision";case WITHHOLDING_CERTIFICATE->"comprobanteRetencion";};
            IndependentSignatureCheck.assertFiscalProfile(signed.bytes(),identityA.certificate(),signed.signedAt(),matcher.group(1),root,version);
        }
        requireUnavailable(tenantB,issuerA,a.id(),TAX_A);
        requireUnavailable(tenantA,issuerA,b.id(),TAX_A);
        requireUnavailable(tenantA,issuerA,UUID.randomUUID(),TAX_A);
        UUID missingIssuer=UUID.randomUUID();
        addIssuer(tenantA,missingIssuer,"0100000002001");
        requireUnavailable(tenantA,missingIssuer,UUID.randomUUID(),"0100000002001");

        var replacement=store(tenantA,issuerA,fileB);
        requireUnavailable(tenantA,issuerA,a.id(),TAX_A);
        var replacementSigned=VertxContextSupport.subscribeAndAwait(()->signer.sign(tenantA,issuerA,replacement.id(),xml(TAX_A)));
        assertEquals(replacement.sha256Fingerprint(),replacementSigned.certificateFingerprint());
        assertTrue(IndependentSignatureCheck.verify(replacementSigned.bytes(),identityB.certificate()));
        assertTrue(VertxContextSupport.subscribeAndAwait(()->certificates.deactivate(tenantB,issuerB,b.id())));
        requireUnavailable(tenantB,issuerB,b.id(),TAX_B);
    }

    private void addIssuer(UUID tenant,UUID issuer,String taxId)throws Throwable {
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        VertxContextSupport.subscribeAndAwait(()->issuers.insert(new Issuer(issuer,tenant,taxId,"Synthetic signer",null,"Cuenca",
                true,null,null,false,SriEnvironment.TEST,RecordStatus.ACTIVE,now,now)));
    }
    private CertificateMetadata store(UUID tenant,UUID issuer,Path file)throws Throwable {
        byte[] bytes=Files.readAllBytes(file);char[] password=password();
        try {return VertxContextSupport.subscribeAndAwait(()->protector.protect(tenant,issuer,UUID.randomUUID(),bytes,password)
                .chain(certificates::replace));}
        finally {Arrays.fill(bytes,(byte)0);Arrays.fill(password,'\0');}
    }
    private FiscalSigner.Signed signNow(UUID tenant,UUID issuer,UUID version,String tax)throws Exception {
        try{return VertxContextSupport.subscribeAndAwait(()->signer.sign(tenant,issuer,version,xml(tax)));}
        catch(Throwable t){throw t instanceof Exception e?e:new RuntimeException(t);}
    }
    private void requireUnavailable(UUID tenant,UUID issuer,UUID version,String tax) {
        var failure=assertThrows(SigningFailure.class,()->VertxContextSupport.subscribeAndAwait(
                ()->signer.sign(tenant,issuer,version,xml(tax))));
        assertEquals(CREDENTIAL_UNAVAILABLE,failure.kind());
        assertFalse(failure.getMessage().contains(tax));
    }
}
