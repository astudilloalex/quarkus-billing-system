package com.astudillo.billing.reconciliation.domain;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway.*;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static com.astudillo.billing.reconciliation.domain.LookupProgress.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationDecisionTest {
    private static final String KEY="0702202501012345678900110010020000000011234567811";
    private static final OffsetDateTime TIME=OffsetDateTime.parse("2025-02-07T14:30:00-05:00");
    private static final ReceiptIdentity ID=new ReceiptIdentity(KEY,"1");
    private static final byte[] WRAPPER={1,2,3};

    @Test void verifiesAllRecordsAndAcceptsOnlyOneUnambiguousFinalDecision(){
        var authorized=record(AuthorizationStatus.AUTHORIZED,KEY,TIME,SriEnvironment.TEST,ID,"receipt");
        var duplicate=record(AuthorizationStatus.AUTHORIZED,KEY,TIME,SriEnvironment.TEST,ID,"receipt");
        var pending=new AuthorizationRecord(AuthorizationStatus.PENDING,"EN PROCESO",null,null,null,null,null,
                null,null,List.of(),new byte[]{9});
        var matching=assertInstanceOf(AuthorizationDecision.Final.class,classify(KEY,List.of(pending,authorized,duplicate)));
        assertTrue(matching.authorized());assertSame(authorized,matching.record());
        var rejected=record(AuthorizationStatus.NOT_AUTHORIZED,null,null,SriEnvironment.TEST,ID,"receipt");
        assertFalse(assertInstanceOf(AuthorizationDecision.Final.class,classify(KEY,List.of(rejected))).authorized());
        assertReason(CONFLICTING_FINALS,classify(KEY,List.of(authorized,rejected)));
        assertReason(CONFLICTING_FINALS,classify(KEY,List.of(authorized,
                record(AuthorizationStatus.AUTHORIZED,KEY,TIME.plusSeconds(1),SriEnvironment.TEST,ID,"receipt"))));
        assertReason(CONFLICTING_FINALS,classify(KEY,List.of(authorized,
                record(AuthorizationStatus.AUTHORIZED,KEY,TIME,SriEnvironment.TEST,ID,"other material"))));
        assertInstanceOf(AuthorizationDecision.Pending.class,classify(KEY,List.of()));
        assertInstanceOf(AuthorizationDecision.Pending.class,classify(KEY,List.of(pending)));
    }

    @Test void rejectsMismatchedAndIncompleteEvidenceWithoutInventingARejection(){
        var authorized=record(AuthorizationStatus.AUTHORIZED,KEY,TIME,SriEnvironment.TEST,ID,"receipt");
        assertReason(IDENTITY_MISMATCH,classify("other query",List.of(authorized)));
        assertReason(IDENTITY_MISMATCH,classify(KEY,List.of(authorized,
                record(AuthorizationStatus.PENDING,null,null,SriEnvironment.PRODUCTION,null,null))));
        assertReason(IDENTITY_MISMATCH,classify(KEY,List.of(record(AuthorizationStatus.AUTHORIZED,KEY,TIME,
                SriEnvironment.TEST,new ReceiptIdentity(KEY,"2"),"receipt"))));
        assertReason(IDENTITY_MISMATCH,classify(KEY,List.of(record(AuthorizationStatus.AUTHORIZED,"other number",TIME,
                SriEnvironment.TEST,ID,"receipt"))));
        assertReason(INCOMPLETE_FINAL,classify(KEY,List.of(record(AuthorizationStatus.AUTHORIZED,KEY,null,
                SriEnvironment.TEST,ID,"receipt"))));
        assertReason(INCOMPLETE_FINAL,classify(KEY,List.of(record(AuthorizationStatus.AUTHORIZED,KEY,TIME,
                SriEnvironment.TEST,null,"unparseable receipt"))));
        assertReason(UNRECOGNIZED,classify(KEY,List.of(record(AuthorizationStatus.UNKNOWN,null,null,null,null,null))));
        var mismatchCount=AuthorizationDecision.classify(KEY,SriEnvironment.TEST,new AuthorizationReply(KEY,KEY,2,List.of(authorized)));
        assertEquals(PROTOCOL_FAILURE,assertInstanceOf(AuthorizationDecision.Technical.class,mismatchCount).reason());
        for(var kind:FailureKind.values()){
            var failure=new Failure(Operation.AUTHORIZATION,kind,false,null,"synthetic");
            var technical=assertInstanceOf(AuthorizationDecision.Technical.class,
                    AuthorizationDecision.classify(KEY,SriEnvironment.TEST,failure));
            assertEquals(kind!=FailureKind.INVALID_REQUEST&&kind!=FailureKind.CONTRACT_UNAVAILABLE,technical.retryable());
        }
    }

    @Test void budgetsBothClaimsAndElapsedTimeAndCapsDeferredDue(){
        var policy=new LookupPolicy(2,Duration.ofSeconds(10),Duration.ofSeconds(4),Duration.ofSeconds(8));
        var start=Instant.parse("2025-02-07T00:00:00Z");
        var first=cycle(start,1);var second=cycle(start,2);var third=cycle(start,3);
        assertTrue(policy.beforeCall(second,start.plusSeconds(9)).isEmpty());
        assertEquals(ATTEMPT_LIMIT,policy.afterCall(second,start.plusSeconds(9)).orElseThrow());
        assertEquals(ATTEMPT_LIMIT,policy.beforeCall(third,start.plusSeconds(9)).orElseThrow());
        assertEquals(ELAPSED_LIMIT,policy.beforeCall(first,start.plusSeconds(10)).orElseThrow());
        assertEquals(start.plusSeconds(4),policy.nextDue(first,start));
        assertEquals(start.plusSeconds(10),policy.nextDue(second,start.plusSeconds(6)));
    }

    private static LookupProgress cycle(Instant at,int count){
        return new LookupProgress(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),at,"worker",at,count,PENDING,at,false,null,0);
    }
    private static AuthorizationDecision.Result classify(String queried,List<AuthorizationRecord> records){
        return AuthorizationDecision.classify(KEY,SriEnvironment.TEST,new AuthorizationReply(KEY,queried,records.size(),records));
    }
    private static void assertReason(LookupProgress.Outcome expected,AuthorizationDecision.Result result){
        assertEquals(expected,assertInstanceOf(AuthorizationDecision.Review.class,result).reason());
    }
    private static AuthorizationRecord record(AuthorizationStatus status,String number,OffsetDateTime time,SriEnvironment environment,
            ReceiptIdentity identity,String receipt){
        return new AuthorizationRecord(status,status.name(),number,time==null?null:time.toString(),time,
                environment==null?null:environment.name(),environment,receipt,identity,List.of(new SriMessage("1","synthetic",
                "AUTHORIZATION","ERROR",null)),WRAPPER);
    }
}
