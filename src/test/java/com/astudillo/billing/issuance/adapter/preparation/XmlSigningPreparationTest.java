package com.astudillo.billing.issuance.adapter.preparation;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuance.application.IssuancePreparation;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.ReviewReason;
import com.astudillo.billing.numbering.domain.*;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.signature.application.*;
import com.astudillo.billing.xml.application.*;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class XmlSigningPreparationTest {
    private static final byte[] UNSIGNED={1,2,3},SIGNED={4,5,6};
    private static final Duration TIMEOUT=Duration.ofSeconds(2);
    private final FiscalDocument document=fixture();
    private final UUID version=UUID.randomUUID();
    private final List<FiscalXml.Stage> validations=new ArrayList<>();
    private final AtomicInteger signCalls=new AtomicInteger();
    private FiscalXmlFailure.Kind xmlFailure;
    private SigningFailure.Kind signingFailure;
    private boolean deferredSigned;
    private final FiscalXml xml=new FiscalXml(){
        @Override public Uni<Prepared> prepare(FiscalDocument doc){
            assertSame(document,doc);
            return xmlFailure==null?Uni.createFrom().item(new Prepared(UNSIGNED,Validation.DEFERRED_TO_SIGNATURE)):
                    Uni.createFrom().failure(new FiscalXmlFailure(xmlFailure,"synthetic"));
        }
        @Override public Uni<Validation> validate(DocumentType type,String schema,byte[] bytes,Stage stage){
            assertEquals(DocumentType.INVOICE,type);assertEquals("1.1.0",schema);
            assertArrayEquals(stage==Stage.SIGNED?SIGNED:UNSIGNED,bytes);validations.add(stage);
            if(xmlFailure!=null)return Uni.createFrom().failure(new FiscalXmlFailure(xmlFailure,"synthetic"));
            return Uni.createFrom().item(stage==Stage.SIGNED&&!deferredSigned?Validation.FULL_SCHEMA:Validation.DEFERRED_TO_SIGNATURE);
        }
    };
    private final FiscalSigner signer=(tenant,issuer,certificate,bytes)->{
        assertEquals(document.identity().series().tenantId(),tenant);assertEquals(document.identity().series().issuerId(),issuer);
        assertEquals(version,certificate);assertArrayEquals(UNSIGNED,bytes);signCalls.incrementAndGet();
        return signingFailure==null?Uni.createFrom().item(new FiscalSigner.Signed(SIGNED,"synthetic",Instant.EPOCH)):
                Uni.createFrom().failure(new SigningFailure(signingFailure,"synthetic"));
    };
    private final XmlSigningPreparation preparation=new XmlSigningPreparation(xml,signer);

    @Test void passesExactScopedBytesAndRequiresFullSignedValidation(){
        byte[] unsigned=preparation.unsigned(document).await().atMost(TIMEOUT);
        assertArrayEquals(UNSIGNED,unsigned);
        byte[] signed=preparation.sign(document,version,unsigned).await().atMost(TIMEOUT);
        assertArrayEquals(SIGNED,signed);assertEquals(1,signCalls.get());
        preparation.validateSigned(document,signed).await().atMost(TIMEOUT);
        assertEquals(List.of(FiscalXml.Stage.UNSIGNED,FiscalXml.Stage.SIGNED),validations);
        deferredSigned=true;
        var failure=assertThrows(IssuancePreparation.Failure.class,()->preparation.validateSigned(document,signed).await().atMost(TIMEOUT));
        assertEquals(ReviewReason.PREPARATION_UNAVAILABLE,failure.reason());
    }

    @Test void missingContractAndInvalidUnsignedNeverReachSigner(){
        xmlFailure=FiscalXmlFailure.Kind.CONTRACT_UNAVAILABLE;
        assertReason(ReviewReason.PREPARATION_UNAVAILABLE,preparation.unsigned(document));
        assertReason(ReviewReason.PREPARATION_UNAVAILABLE,preparation.sign(document,version,UNSIGNED));
        xmlFailure=FiscalXmlFailure.Kind.INVALID_XML;
        assertReason(ReviewReason.INVALID_XML,preparation.sign(document,version,UNSIGNED));
        assertEquals(0,signCalls.get());
        xmlFailure=null;signingFailure=SigningFailure.Kind.CREDENTIAL_UNAVAILABLE;
        assertReason(ReviewReason.SIGNER_UNAVAILABLE,preparation.sign(document,version,UNSIGNED));
        assertEquals(1,signCalls.get());
    }
    private static void assertReason(ReviewReason reason,Uni<byte[]> operation){
        assertEquals(reason,assertThrows(IssuancePreparation.Failure.class,()->operation.await().atMost(TIMEOUT)).reason());
    }
    private static FiscalDocument fixture(){
        String ruc="0101234567890",numeric="01234567";var date=LocalDate.of(2025,2,7);
        var series=new FiscalSeries(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
                ruc,"001","002",DocumentType.INVOICE,SriEnvironment.TEST);
        var key=AccessKey.generate(date,DocumentType.INVOICE,ruc,SriEnvironment.TEST,"001","002",1,numeric);
        var identity=new DocumentIdentity(UUID.randomUUID(),series,date,"000000001",key,numeric,"1.1.0");
        return FiscalDocument.accepted(identity,new FiscalSnapshot(new FiscalSnapshot.IssuerSnapshot(ruc,"Synthetic",null,
                "Cuenca","Fixture site","001","002",true,null,null,false),Map.of()),Instant.EPOCH);
    }
}
