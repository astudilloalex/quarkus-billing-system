package com.astudillo.billing.document.adapter.http;

import com.astudillo.billing.artifact.application.ArtifactRepository;
import com.astudillo.billing.artifact.domain.ArtifactKind;
import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.numbering.application.AccessKeyGenerator;
import com.astudillo.billing.numbering.domain.FiscalSeries;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.adapter.oidc.OidcTokens;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import static com.astudillo.billing.document.domain.DocumentState.*;
import static com.astudillo.billing.document.domain.TransitionCommand.Signal.*;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class DocumentQueryResourceTest {
    private static final Instant CREATED=Instant.parse("2025-02-07T14:30:00.123456Z");
    private static final LocalDate DATE=LocalDate.of(2025,2,7);
    private static final String PARTY="0100000000";
    @Inject TenantRegistry tenants;
    @Inject IssuerRepository issuers;
    @Inject LocationRepository locations;
    @Inject DocumentRepository documents;
    @Inject ArtifactRepository artifacts;
    @Inject AccessKeyGenerator keys;
    EmissionSite a,b;
    UUID namespace;
    String reader,foreign;
    FiscalDocument invoice,credit,guide,debit,otherInvoice;

    @BeforeEach void setup()throws Throwable{
        namespace=UUID.randomUUID();
        a=site();b=site();
        reader=OidcTokens.token(a.issuer().tenantId(),"billing-reader","valid");
        foreign=OidcTokens.token(b.issuer().tenantId(),"billing-reader","valid");
        invoice=seed(a,DocumentType.INVOICE,1,1,DATE,Map.of("buyer",party(PARTY),"total",new java.math.BigDecimal("24.00")));
        credit=seed(a,DocumentType.CREDIT_NOTE,1,2,DATE,Map.of("buyer",party(PARTY),"reason","Synthetic return"));
        // Two appearances of the same identifier must still produce one document.
        guide=seed(a,DocumentType.DISPATCH_GUIDE,1,3,DATE,Map.of("recipients",List.of(party(PARTY),party(PARTY),party("0100000000001"))));
        debit=seed(a,DocumentType.DEBIT_NOTE,1,4,DATE.plusDays(1),Map.of("buyer",party("0200000000")));
        otherInvoice=seed(b,DocumentType.INVOICE,1,5,DATE,Map.of("buyer",party(PARTY)));
    }
    private static Map<String,Object> party(String number){return Map.of("identificationNumber",number,"legalName","Synthetic Party");}

    private EmissionSite site()throws Throwable{
        UUID tenant=UUID.randomUUID(),issuer=UUID.randomUUID(),establishment=UUID.randomUUID(),point=UUID.randomUUID();
        String ruc="01"+String.format(Locale.ROOT,"%011d",new SecureRandom().nextLong(100_000_000_000L));
        VertxContextSupport.subscribeAndAwait(()->tenants.addTenant(new Tenant(tenant,"Search fixture",true)));
        var company=new Issuer(issuer,tenant,ruc,"Synthetic search issuer",null,"Cuenca",false,null,null,false,SriEnvironment.TEST,
                RecordStatus.ACTIVE,CREATED,CREATED);
        VertxContextSupport.subscribeAndAwait(()->issuers.insert(company));
        var location=new Establishment(establishment,tenant,issuer,"001","Fixture",RecordStatus.ACTIVE,CREATED,CREATED);
        VertxContextSupport.subscribeAndAwait(()->locations.insertEstablishment(location));
        var emission=new EmissionPoint(point,tenant,establishment,"002",null,RecordStatus.ACTIVE,CREATED,CREATED);
        VertxContextSupport.subscribeAndAwait(()->locations.insertPoint(emission));
        return new EmissionSite(company,location,emission);
    }

    private FiscalDocument seed(EmissionSite site,DocumentType type,int number,long order,LocalDate date,Map<String,Object> data)throws Throwable{
        var series=FiscalSeries.from(site,type,SriEnvironment.TEST);
        String version=switch(type){case INVOICE,PURCHASE_SETTLEMENT,CREDIT_NOTE,DISPATCH_GUIDE->"1.1.0";case DEBIT_NOTE->"1.0.0";case WITHHOLDING_CERTIFICATE->"2.0.0";};
        var generated=keys.generate(date,series,number,"12345678");
        var id=new UUID(namespace.getMostSignificantBits(),order);
        var identity=new DocumentIdentity(id,series,date,String.format(Locale.ROOT,"%09d",number),generated.accessKey(),generated.numericCode(),version);
        var document=FiscalDocument.accepted(identity,new FiscalSnapshot(FiscalSnapshot.IssuerSnapshot.from(site),data),CREATED);
        return VertxContextSupport.subscribeAndAwait(()->documents.insert(document,"fixture","query-seed"));
    }

    @Test void descendingCompositeCursorVisitsSameTimestampMatchesOnceAndStayScoped()throws Throwable{
        var visited=new ArrayList<String>();String cursor=null;
        for(int page=0;page<3;page++){
            var request=given().auth().oauth2(reader).queryParam("counterpartyIdentification",PARTY)
                    .queryParam("limit",1).queryParam("issuedFrom",DATE.toString()).queryParam("issuedTo",DATE.toString());
            if(cursor!=null)request.queryParam("cursor",cursor);
            var result=request.get("/api/v1/documents").then().statusCode(200).body("items.size()",equalTo(1))
                    .body("items[0].createdAt",equalTo(CREATED.toString())).body("items[0]",not(hasKey("fiscalData"))).extract().jsonPath();
            visited.add(result.getString("items[0].id"));cursor=result.getString("nextCursor");
            if(page<2)assertNotNull(cursor);else assertNull(cursor);
        }
        assertEquals(List.of(guide.identity().id().toString(),credit.identity().id().toString(),invoice.identity().id().toString()),visited);
        given().auth().oauth2(foreign).queryParam("counterpartyIdentification",PARTY).get("/api/v1/documents")
                .then().statusCode(200).body("items.size()",equalTo(1)).body("items[0].id",equalTo(otherInvoice.identity().id().toString()));
        given().auth().oauth2(reader).queryParam("issuerId",a.issuer().id()).queryParam("establishmentId",a.establishment().id())
                .queryParam("emissionPointId",a.point().id()).queryParam("documentType","CREDIT_NOTE").queryParam("status","QUEUED")
                .queryParam("accessKey",credit.identity().accessKey()).queryParam("issuedFrom",DATE.toString()).queryParam("issuedTo",DATE.toString())
                .get("/api/v1/documents").then().statusCode(200).body("items.size()",equalTo(1))
                .body("items[0].id",equalTo(credit.identity().id().toString())).body("nextCursor",nullValue());
        given().auth().oauth2(reader).queryParam("issuerId",b.issuer().id()).get("/api/v1/documents")
                .then().statusCode(200).body("items",empty()).body("nextCursor",nullValue());
        given().auth().oauth2(reader).queryParam("accessKey",otherInvoice.identity().accessKey()).get("/api/v1/documents")
                .then().statusCode(200).body("items",empty());
        long indexed=VertxContextSupport.subscribeAndAwait(()->Panache.withSession(()->Panache.getSession().chain(session->
                session.createNativeQuery("select count(*) from billing.document_counterparties where tenant_id=:tenant and document_id=:doc",Long.class)
                        .setParameter("tenant",a.issuer().tenantId()).setParameter("doc",guide.identity().id()).getSingleResult())));
        assertEquals(2,indexed);
    }

    @Test void invalidFiltersCursorAndMissingResourcesUseEnglishProblemContract(){
        given().auth().oauth2(reader).queryParam("cursor","not-a-cursor").get("/api/v1/documents")
                .then().statusCode(400).body("code",equalTo("INVALID_CURSOR"));
        for(String limit:List.of("0","101","abc"))given().auth().oauth2(reader).queryParam("limit",limit).get("/api/v1/documents")
                .then().statusCode(422).body("errors[0].field",equalTo("limit"));
        given().auth().oauth2(reader).queryParam("documentType","unknown").get("/api/v1/documents")
                .then().statusCode(422).body("errors[0].field",equalTo("documentType"));
        given().auth().oauth2(reader).queryParam("status","unknown").get("/api/v1/documents")
                .then().statusCode(422).body("errors[0].field",equalTo("status"));
        given().auth().oauth2(reader).queryParam("issuedFrom","2025-02-08").queryParam("issuedTo","2025-02-07").get("/api/v1/documents")
                .then().statusCode(422).body("errors[0].field",equalTo("issuedTo"));
        given().auth().oauth2(reader).queryParam("issuedFrom","2025-02-30").get("/api/v1/documents")
                .then().statusCode(422).body("errors[0].field",equalTo("issuedFrom"));
        given().auth().oauth2(reader).get("/api/v1/documents/"+UUID.randomUUID()).then().statusCode(404);
        given().auth().oauth2(foreign).get("/api/v1/documents/"+invoice.identity().id()).then().statusCode(404);
        given().auth().oauth2(reader).get("/api/v1/documents/"+invoice.identity().id()+"/artifacts/unknown").then().statusCode(404);
        given().get("/api/v1/documents").then().statusCode(401);
    }

    @Test void detailShowsOriginalDiagnosticsAndDownloadsOnlyExistingExactBytes()throws Throwable{
        var message=new SriMessage("35","Mensaje fiscal sintético","RECEPTION","ERROR","Detalle original á");
        var rejected=transition(credit,CLAIM,List.of(),null);
        rejected=transition(rejected,DEFINITIVE_REFUSAL,List.of(message),null);
        String rejection="/api/v1/documents/"+rejected.identity().id();
        given().auth().oauth2(reader).get(rejection).then().statusCode(200).body("status",equalTo("REJECTED"))
                .body("authorizationNumber",nullValue()).body("authorizedAt",nullValue()).body("availableArtifacts",empty())
                .body("sriMessages[0].code",equalTo("35")).body("sriMessages[0].message",equalTo(message.message()))
                .body("sriMessages[0].type",equalTo("ERROR")).body("sriMessages[0].additionalInformation",equalTo(message.additionalInformation()))
                .body("reviewReason",nullValue());
        given().auth().oauth2(reader).queryParam("status","REJECTED").get("/api/v1/documents").then().statusCode(200)
                .body("items.size()",equalTo(1)).body("items[0].id",equalTo(rejected.identity().id().toString()));

        var authorized=transition(invoice,CLAIM,List.of(),null);
        var evidence=new AuthorizationEvidence(invoice.identity().accessKey(),OffsetDateTime.parse("2025-02-07T14:30:00-05:00"));
        authorized=transition(authorized,AUTHORIZATION_CONFIRMED,List.of(),evidence);
        var docId=authorized.identity().id();var tenant=a.issuer().tenantId();String base="/api/v1/documents/"+docId;
        byte[] signed="<factura>Synthetic signed fixture</factura>".getBytes(StandardCharsets.UTF_8);
        byte[] wrapper=("<autorizacion><estado>AUTORIZADO</estado><comprobante><![CDATA["+new String(signed,StandardCharsets.UTF_8)+"]]></comprobante></autorizacion>").getBytes(StandardCharsets.UTF_8);
        VertxContextSupport.subscribeAndAwait(()->artifacts.storeOnce(tenant,docId,ArtifactKind.SIGNED_XML,signed));
        VertxContextSupport.subscribeAndAwait(()->artifacts.storeOnce(tenant,docId,ArtifactKind.AUTHORIZED_XML,wrapper));
        for(String role:List.of("billing-reader","billing-writer","billing-admin")){
            given().auth().oauth2(OidcTokens.token(tenant,role,"valid")).get(base).then().statusCode(200)
                    .body("issuerId",equalTo(a.issuer().id().toString())).body("emissionPointId",equalTo(a.point().id().toString()))
                    .body("status",equalTo("AUTHORIZED")).body("authorizationNumber",equalTo(evidence.number()))
                    .body("availableArtifacts",contains("authorized-xml","signed-xml")).body("fiscalData.buyer.identificationNumber",equalTo(PARTY))
                    .body("sriMessages",empty());
        }
        assertArrayEquals(signed,given().auth().oauth2(reader).get(base+"/artifacts/signed-xml").then().statusCode(200)
                .contentType("application/xml").header("Content-Disposition",containsString(docId+"-signed-xml.xml")).extract().asByteArray());
        assertArrayEquals(wrapper,given().auth().oauth2(reader).get(base+"/artifacts/authorized-xml").then().statusCode(200)
                .contentType("application/xml").extract().asByteArray());
        given().auth().oauth2(reader).get(base+"/artifacts/ride-pdf").then().statusCode(404);
        // A byte-storage fixture, not a claim of PDF rendering (that is #27).
        byte[] pdf="%PDF-1.4\n% synthetic stored fixture\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        VertxContextSupport.subscribeAndAwait(()->artifacts.storeOnce(tenant,docId,ArtifactKind.RIDE_PDF,pdf));
        assertArrayEquals(pdf,given().auth().oauth2(reader).get(base+"/artifacts/ride-pdf").then().statusCode(200)
                .contentType("application/pdf").header("Content-Disposition",containsString(docId+"-ride-pdf.pdf")).extract().asByteArray());
        given().auth().oauth2(reader).get(base).then().statusCode(200).body("availableArtifacts",contains("authorized-xml","ride-pdf","signed-xml"));
        given().auth().oauth2(foreign).get(base+"/artifacts/signed-xml").then().statusCode(404);
        given().auth().oauth2(foreign).get(base+"/artifacts/ride-pdf").then().statusCode(404);
    }

    private FiscalDocument transition(FiscalDocument document,TransitionCommand.Signal signal,List<SriMessage> messages,AuthorizationEvidence evidence)throws Throwable{
        String key=signal==AUTHORIZATION_CONFIRMED||signal==DEFINITIVE_REFUSAL?document.identity().accessKey():null;
        var command=new TransitionCommand(signal,key,evidence,messages,"fixture","query-test",CREATED.plusSeconds(document.version()+1));
        var result=VertxContextSupport.subscribeAndAwait(()->documents.transition(document.identity().series().tenantId(),
                document.identity().id(),document.version(),document.state(),command));
        assertEquals(DocumentRepository.Outcome.APPLIED,result.outcome());return result.document();
    }
}
