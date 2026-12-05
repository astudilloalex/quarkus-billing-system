package com.astudillo.billing.issuance.domain;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.ReviewReason;
import com.astudillo.billing.sri.application.SriGateway.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReceptionDecisionTest {
    @Test void onlyCorrelatedDocumentedReturnsRejectAndDuplicateOrTechnicalEvidenceReconciles(){
        String key="fixture-key";
        assertEquals(ReceptionDecision.Kind.RECEIVED,ReceptionDecision.classify(key,
                new ReceptionReply(key,ReceptionStatus.RECEIVED,"RECIBIDA",List.of())).kind());
        assertEquals(ReceptionDecision.Kind.DEFINITIVE_RETURN,decision(key,key,"35").kind());
        for(String code:List.of("43","045","70")) {
            var result=decision(key,key,code);
            assertEquals(ReceptionDecision.Kind.RECONCILE,result.kind());
            assertEquals(ReviewReason.RECEPTION_KEY_RECONCILIATION,result.reason());
            assertEquals(code,result.messages().getFirst().code());
        }
        assertEquals(ReceptionDecision.Kind.RECONCILE,decision(key,key,"50").kind());
        assertEquals(ReceptionDecision.Kind.RECONCILE,decision(key,key,"999").kind());
        assertEquals(ReceptionDecision.Kind.RECONCILE,decision(key,"other-key","35").kind());
        assertEquals(ReviewReason.RECEPTION_UNCERTAIN,ReceptionDecision.classify(key,
                new Failure(Operation.RECEPTION,FailureKind.READ_TIMEOUT,true,null,"Fixture timeout")).reason());
    }
    private static ReceptionDecision decision(String key,String reported,String code){
        return ReceptionDecision.classify(key,new ReceptionReply(key,ReceptionStatus.RETURNED,"DEVUELTA",
                List.of(new ReceiptRecord(reported,List.of(new SriMessage(code,"Mensaje original","RECEPTION","ERROR",null))))));
    }
}
