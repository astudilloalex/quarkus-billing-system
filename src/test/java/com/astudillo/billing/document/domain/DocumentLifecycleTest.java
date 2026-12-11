package com.astudillo.billing.document.domain;

import com.astudillo.billing.numbering.domain.*;
import com.astudillo.billing.shared.domain.*;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static com.astudillo.billing.document.domain.DocumentState.*;
import static com.astudillo.billing.document.domain.TransitionCommand.Signal.*;
import static org.junit.jupiter.api.Assertions.*;

class DocumentLifecycleTest {
    static final Instant AT=Instant.parse("2026-02-07T12:00:00Z");
    static final AuthorizationEvidence AUTH=new AuthorizationEvidence("local-authorization",OffsetDateTime.parse("2026-02-07T07:05:00-05:00"));

    static FiscalDocument fixture(DocumentState state) {
        var series=new FiscalSeries(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
                "0990000000001","001","002",DocumentType.INVOICE,SriEnvironment.TEST);
        var date=LocalDate.parse("2026-02-07");
        var identity=new DocumentIdentity(UUID.randomUUID(),series,date,"000000001",
                AccessKey.generate(date,series.documentType(),series.issuerTaxId(),series.environment(),"001","002",1,"12345678"),
                "12345678","1.1.0");
        var snap=new FiscalSnapshot(new FiscalSnapshot.IssuerSnapshot(series.issuerTaxId(),"Demo",null,"Cuenca","Cuenca","001","002",
                false,null,null,false),Map.of("buyer",Map.of("legalName","Synthetic")));
        return new FiscalDocument(identity,snap,state,state==QUEUED?0:1,AT,AT,List.of(),state==AUTHORIZED?AUTH:null);
    }

    static TransitionCommand cmd(FiscalDocument doc,TransitionCommand.Signal signal) {
        String key=switch(signal) {
            case RECEIPT_CONFIRMED,DEFINITIVE_REFUSAL,AUTHORIZATION_CONFIRMED -> doc.identity().accessKey();
            default -> null;
        };
        return new TransitionCommand(signal,key,signal==AUTHORIZATION_CONFIRMED?AUTH:null,List.of(),"worker","fixture",AT.plusSeconds(1));
    }

    record Case(DocumentState before,TransitionCommand.Signal signal,DocumentState after) {}
    @Test
    void allAllowedTransitionsAndVersion() {
        for(var c:List.of(new Case(QUEUED,CLAIM,PROCESSING),new Case(QUEUED,CANCEL_LOCAL,CANCELLED),
            new Case(PROCESSING,RECEIPT_CONFIRMED,RECEIVED),new Case(PROCESSING,DEFINITIVE_REFUSAL,REJECTED),
            new Case(PROCESSING,EXHAUSTED_OR_AMBIGUOUS,REVIEW_REQUIRED),new Case(PROCESSING,AUTHORIZATION_CONFIRMED,AUTHORIZED),
            new Case(RECEIVED,DEFINITIVE_REFUSAL,REJECTED),new Case(RECEIVED,EXHAUSTED_OR_AMBIGUOUS,REVIEW_REQUIRED),
            new Case(REVIEW_REQUIRED,RETRY_ISSUANCE,QUEUED),new Case(PROCESSING,RETRY_ISSUANCE,QUEUED),
            new Case(RECEIVED,AUTHORIZATION_CONFIRMED,AUTHORIZED),new Case(REVIEW_REQUIRED,RECEIPT_CONFIRMED,RECEIVED),
            new Case(REVIEW_REQUIRED,DEFINITIVE_REFUSAL,REJECTED),new Case(REVIEW_REQUIRED,AUTHORIZATION_CONFIRMED,AUTHORIZED))) {
            var d=fixture(c.before); var result=DocumentLifecycle.evaluate(d,cmd(d,c.signal));
            assertEquals(DocumentLifecycle.DecisionKind.APPLY,result.kind(),c.toString());
            assertEquals(c.after,result.document().state()); assertEquals(d.version()+1,result.document().version());
            assertEquals(c.after==AUTHORIZED?AUTH:null,result.document().authorization());
            assertEquals(d.snapshot(),result.document().snapshot());
            assertEquals(d.identity(),result.document().identity());
        }
    }

    @Test
    void duplicatesLateResultsAndNoEvidenceDoNotMoveState() {
        for(var state:List.of(AUTHORIZED,REJECTED,CANCELLED)) {
            var d=fixture(state);
            for(var signal:List.of(RECEIPT_CONFIRMED,AUTHORIZATION_CONFIRMED,DEFINITIVE_REFUSAL,NO_NEW_EVIDENCE,CLAIM,RETRY_ISSUANCE)) {
                var decision=DocumentLifecycle.evaluate(d,cmd(d,signal));
                assertEquals(DocumentLifecycle.DecisionKind.NO_OP,decision.kind()); assertEquals(d,decision.document());
            }
        }
        var received=fixture(RECEIVED);
        assertEquals(DocumentLifecycle.DecisionKind.NO_OP,DocumentLifecycle.evaluate(received,cmd(received,RECEIPT_CONFIRMED)).kind());
        assertEquals(DocumentLifecycle.DecisionKind.NO_OP,DocumentLifecycle.evaluate(received,cmd(received,NO_NEW_EVIDENCE)).kind());
        assertEquals(DocumentLifecycle.DecisionKind.INVALID,DocumentLifecycle.evaluate(received,cmd(received,CANCEL_LOCAL)).kind());
        assertEquals(DocumentLifecycle.DecisionKind.INVALID,DocumentLifecycle.evaluate(received,cmd(received,RETRY_ISSUANCE)).kind());
        var queued=fixture(QUEUED);
        assertEquals(DocumentLifecycle.DecisionKind.INVALID,DocumentLifecycle.evaluate(queued,cmd(queued,RETRY_ISSUANCE)).kind());
        var processing=fixture(PROCESSING);
        assertEquals(DocumentLifecycle.DecisionKind.INVALID,DocumentLifecycle.evaluate(processing,cmd(processing,CANCEL_LOCAL)).kind());
        assertEquals(DocumentLifecycle.DecisionKind.INVALID,DocumentLifecycle.evaluate(processing,
                new TransitionCommand(AUTHORIZATION_CONFIRMED,"wrong-key",AUTH,List.of(),"worker","fixture",AT)).kind());
        assertNull(DocumentLifecycle.evaluate(processing,cmd(processing,NO_NEW_EVIDENCE)).document().authorization());
    }
}
