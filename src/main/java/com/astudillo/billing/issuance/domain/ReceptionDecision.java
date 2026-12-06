package com.astudillo.billing.issuance.domain;

import com.astudillo.billing.document.domain.SriMessage;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.ReviewReason;
import com.astudillo.billing.sri.application.SriGateway.*;
import java.util.*;

/** Conservative receipt classification based on SRI offline sheet 2.32, section 11. */
public record ReceptionDecision(Kind kind,ReviewReason reason,List<SriMessage> messages) {
    public enum Kind { RECEIVED, DEFINITIVE_RETURN, RECONCILE }
    private static final Set<String> KEY_RECONCILIATION=Set.of("43","45","70");
    private static final Set<String> DEFINITIVE_RECEPTION_ERRORS=Set.of("26","28","35","36","47","48","49","65","67","82","92");
    public ReceptionDecision {messages=List.copyOf(messages);}

    public static ReceptionDecision classify(String expectedKey,ReceptionOutcome outcome){
        if(outcome instanceof Failure)return reconcile(ReviewReason.RECEPTION_UNCERTAIN,List.of());
        var reply=(ReceptionReply)outcome;
        var messages=reply.allMessages();
        if(!expectedKey.equals(reply.requestedKey())||reply.records().stream().anyMatch(
                r->r.accessKey()!=null&&!expectedKey.equals(r.accessKey().strip())))
            return reconcile(ReviewReason.RECEPTION_UNRECOGNIZED,messages);
        if(messages.stream().map(m->canonicalCode(m.code())).anyMatch(KEY_RECONCILIATION::contains))
            return reconcile(ReviewReason.RECEPTION_KEY_RECONCILIATION,messages);
        var errors=messages.stream().filter(m->"ERROR".equals(m.type())).toList();
        if(reply.status()==ReceptionStatus.RECEIVED){
            if(!errors.isEmpty())return reconcile(ReviewReason.RECEPTION_UNRECOGNIZED,messages);
            return new ReceptionDecision(Kind.RECEIVED,null,messages);
        }
        // A missing/mismatched record, warning-only reply, unknown error or
        // internal-server code is not enough evidence of fiscal rejection.
        boolean matched=!reply.records().isEmpty()&&reply.records().stream().allMatch(
                r->r.accessKey()!=null&&expectedKey.equals(r.accessKey().strip()));
        if(matched&&!errors.isEmpty()&&errors.stream().allMatch(m->DEFINITIVE_RECEPTION_ERRORS.contains(canonicalCode(m.code()))))
            return new ReceptionDecision(Kind.DEFINITIVE_RETURN,null,messages);
        return reconcile(ReviewReason.RECEPTION_UNRECOGNIZED,messages);
    }
    private static ReceptionDecision reconcile(ReviewReason reason,List<SriMessage> messages){
        return new ReceptionDecision(Kind.RECONCILE,reason,messages);
    }
    private static String canonicalCode(String code){
        if(code==null||!code.strip().matches("[0-9]{1,6}"))return "";
        return Integer.toString(Integer.parseInt(code.strip()));
    }
}
