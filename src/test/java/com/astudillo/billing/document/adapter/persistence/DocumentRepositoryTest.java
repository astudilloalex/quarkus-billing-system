package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.issuer.application.IssuerRepository;
import com.astudillo.billing.issuer.domain.Issuer;
import com.astudillo.billing.location.application.LocationRepository;
import com.astudillo.billing.location.domain.*;
import com.astudillo.billing.numbering.application.*;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import org.junit.jupiter.api.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import static com.astudillo.billing.document.domain.DocumentState.*;
import static com.astudillo.billing.document.domain.TransitionCommand.Signal.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class DocumentRepositoryTest {
    @Inject TenantRegistry tenants;
    @Inject IssuerRepository issuers;
    @Inject LocationRepository locations;
    @Inject SequenceService sequences;
    @Inject AccessKeyGenerator keys;
    @Inject DocumentRepository documents;
    UUID tenant,other,issuerId,pointId;
    FiscalDocument accepted;

    @BeforeEach
    void setup() throws Throwable {
        tenant=UUID.randomUUID();other=UUID.randomUUID();issuerId=UUID.randomUUID();pointId=UUID.randomUUID();
        var now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(tenant,"Doc fixture",true)));
        VertxContextSupport.subscribeAndAwait(() -> tenants.addTenant(new Tenant(other,"Other",true)));
        String ruc="01"+String.format(Locale.ROOT,"%011d",new java.security.SecureRandom().nextLong(100_000_000_000L));
        VertxContextSupport.subscribeAndAwait(() -> issuers.insert(new Issuer(issuerId,tenant,ruc,"Original name",null,"Cuenca",true,
                "123",null,false,SriEnvironment.TEST,RecordStatus.ACTIVE,now,now)));
        UUID estab=UUID.randomUUID();
        VertxContextSupport.subscribeAndAwait(() -> locations.insertEstablishment(new Establishment(estab,tenant,issuerId,
                "001","Original location",RecordStatus.ACTIVE,now,now)));
        VertxContextSupport.subscribeAndAwait(() -> locations.insertPoint(new EmissionPoint(pointId,tenant,estab,"002",null,RecordStatus.ACTIVE,now,now)));
        accepted=VertxContextSupport.subscribeAndAwait(() -> Panache.withTransaction(() ->
            locations.resolvePoint(tenant,pointId).chain(site -> sequences.allocate(tenant,issuerId,pointId,DocumentType.INVOICE,SriEnvironment.TEST)
                .chain(allocation -> {
                    var date=LocalDate.parse("2026-02-07");var k=keys.generate(date,allocation.series(),allocation.number(),"01234567");
                    var identity=new DocumentIdentity(UUID.randomUUID(),allocation.series(),date,
                        String.format(Locale.ROOT,"%09d",allocation.number()),k.accessKey(),k.numericCode(),"1.1.0");
                    var snapshot=new FiscalSnapshot(FiscalSnapshot.IssuerSnapshot.from(site.orElseThrow()),
                        Map.of("lines",List.of(Map.of("description","Café & libros","unitPrice",new BigDecimal("12.50")))));
                    return documents.insert(FiscalDocument.accepted(identity,snapshot,now),"synthetic-writer","acceptance");
                }))));
    }

    TransitionCommand command(TransitionCommand.Signal signal) {
        var evidence=switch(signal){case RECEIPT_CONFIRMED,DEFINITIVE_REFUSAL,AUTHORIZATION_CONFIRMED -> accepted.identity().accessKey();default -> null;};
        return new TransitionCommand(signal,evidence,signal==AUTHORIZATION_CONFIRMED?new AuthorizationEvidence("local-authorization",
            OffsetDateTime.parse("2026-02-07T07:05:00-05:00")):null,List.of(new SriMessage("43","Mensaje original á","RECEPTION","INFO","Detalle")),
            "fixture-worker","local-fixture",Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    DocumentRepository.TransitionResult transition(UUID scope,long version,DocumentState status,TransitionCommand.Signal signal) throws Throwable {
        return VertxContextSupport.subscribeAndAwait(() -> documents.transition(scope,accepted.identity().id(),version,status,command(signal)));
    }

    @Test
    void roundTripSnapshotAndScopedTransitions() throws Throwable {
        var id=accepted.identity().id();
        var found=VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow();
        assertEquals(accepted,found);assertEquals("000000001",found.identity().sequence());assertEquals("01234567",found.identity().numericCode());
        assertEquals(LocalDate.parse("2026-02-07"),found.identity().issueDate());
        VertxContextSupport.subscribeAndAwait(() -> issuers.update(tenant,issuerId,old ->
            new Issuer(old.id(),old.tenantId(),old.taxId(),"Changed issuer",old.tradeName(),old.headOfficeAddress(),old.accountingRequired(),
                old.specialTaxpayerNumber(),old.withholdingAgentCode(),old.rimpeTaxpayer(),old.environment(),old.status(),old.createdAt(),old.updatedAt())));
        assertEquals("Original name",VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow().snapshot().issuer().legalName());
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(other,id)).isEmpty());
        assertEquals(DocumentRepository.Outcome.NOT_FOUND,transition(other,0,QUEUED,CLAIM).outcome());
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,0,QUEUED,CLAIM).outcome());
        assertEquals(DocumentRepository.Outcome.INVALID,transition(tenant,1,PROCESSING,CANCEL_LOCAL).outcome());
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,1,PROCESSING,RECEIPT_CONFIRMED).outcome());
        assertEquals(DocumentRepository.Outcome.NO_OP,transition(tenant,1,PROCESSING,RECEIPT_CONFIRMED).outcome());
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,2,RECEIVED,AUTHORIZATION_CONFIRMED).outcome());
        assertEquals(DocumentRepository.Outcome.NO_OP,transition(tenant,2,RECEIVED,DEFINITIVE_REFUSAL).outcome());
        var doc=VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow();
        assertEquals(AUTHORIZED,doc.state());assertEquals(3,doc.version());assertEquals("Mensaje original á",doc.sriMessages().getFirst().message());
        assertEquals(OffsetDateTime.parse("2026-02-07T07:05:00-05:00"),doc.authorization().date());
        var events=VertxContextSupport.subscribeAndAwait(() -> documents.history(tenant,id));
        assertEquals(List.of(QUEUED,PROCESSING,RECEIVED,AUTHORIZED),events.stream().map(DocumentTransition::current).toList());
        assertNull(events.getFirst().previous());assertEquals("synthetic-writer",events.getFirst().actor());
        assertEquals("local-fixture",events.getLast().source());assertNotNull(events.getLast().occurredAt());
        assertTrue(VertxContextSupport.subscribeAndAwait(() -> documents.history(other,id)).isEmpty());
    }

    @Test
    void rollbackLeavesDocumentAndHistoryUnchanged() throws Throwable {
        var id=accepted.identity().id();
        assertThrows(IllegalStateException.class, () -> VertxContextSupport.subscribeAndAwait(() ->
            Panache.withTransaction(() -> documents.transition(tenant,id,0,QUEUED,command(CLAIM)).chain(result -> {
                assertEquals(DocumentRepository.Outcome.APPLIED,result.outcome());
                return Uni.createFrom().failure(new IllegalStateException("Rollback fixture"));
            }))));
        assertEquals(QUEUED,VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,id)).orElseThrow().state());
        assertEquals(1,VertxContextSupport.subscribeAndAwait(() -> documents.history(tenant,id)).size());
    }

    @Test
    void twoStaleWritersCannotBothWin() throws Throwable {
        assertEquals(DocumentRepository.Outcome.APPLIED,transition(tenant,0,QUEUED,CLAIM).outcome());
        try(var executor=Executors.newFixedThreadPool(2)) {
            Future<DocumentRepository.Outcome> a=executor.submit(() -> attempt(RECEIPT_CONFIRMED));
            Future<DocumentRepository.Outcome> b=executor.submit(() -> attempt(DEFINITIVE_REFUSAL));
            var outcomes=List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
            assertEquals(1,outcomes.stream().filter(o -> o==DocumentRepository.Outcome.APPLIED).count());
        }
        var doc=VertxContextSupport.subscribeAndAwait(() -> documents.findDocument(tenant,accepted.identity().id())).orElseThrow();
        assertEquals(2,doc.version());
        assertEquals(3,VertxContextSupport.subscribeAndAwait(() -> documents.history(tenant,accepted.identity().id())).size());
    }

    DocumentRepository.Outcome attempt(TransitionCommand.Signal signal) throws Exception {
        try {return transition(tenant,1,PROCESSING,signal).outcome();}
        catch(Throwable t) {throw t instanceof Exception e?e:new RuntimeException(t);}
    }
}
