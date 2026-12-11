package com.astudillo.billing.document.domain;

import static com.astudillo.billing.document.domain.DocumentState.*;
import static com.astudillo.billing.document.domain.TransitionCommand.Signal.*;

public final class DocumentLifecycle {
    private DocumentLifecycle() {}
    public enum DecisionKind { APPLY, NO_OP, INVALID }
    public record Decision(DecisionKind kind,FiscalDocument document) {}

    public static Decision evaluate(FiscalDocument original,TransitionCommand cmd) {
        var signal=cmd.signal();
        var state=original.state();
        boolean fiscal=signal==RECEIPT_CONFIRMED || signal==DEFINITIVE_REFUSAL || signal==AUTHORIZATION_CONFIRMED;
        if(fiscal && !original.identity().accessKey().equals(cmd.evidenceAccessKey())) return invalid(original);
        if(signal==AUTHORIZATION_CONFIRMED && cmd.authorization()==null) return invalid(original);
        if(signal!=AUTHORIZATION_CONFIRMED && cmd.authorization()!=null) return invalid(original);
        if(signal==NO_NEW_EVIDENCE) return noop(original);
        if(signal==CANCEL_LOCAL) {
            if(state==CANCELLED) return noop(original);
            return state==QUEUED?apply(original,cmd,CANCELLED):invalid(original);
        }
        if(state.terminal()) return noop(original); // duplicate, late or conflicting evidence never rewrites a terminal fact.
        if(signal==CLAIM) return state==QUEUED?apply(original,cmd,PROCESSING):noop(original);
        // The issuance retry use case must first prove there is no reception
        // marker or outstanding work; historical jobs must remain intact.
        if(signal==RETRY_ISSUANCE)
            return state==REVIEW_REQUIRED||state==PROCESSING?apply(original,cmd,QUEUED):invalid(original);
        if(state==QUEUED) return invalid(original);
        return switch(signal) {
            case RECEIPT_CONFIRMED -> state==RECEIVED?noop(original):apply(original,cmd,RECEIVED);
            case DEFINITIVE_REFUSAL -> apply(original,cmd,REJECTED);
            case AUTHORIZATION_CONFIRMED -> apply(original,cmd,AUTHORIZED);
            case EXHAUSTED_OR_AMBIGUOUS -> state==REVIEW_REQUIRED?noop(original):apply(original,cmd,REVIEW_REQUIRED);
            default -> invalid(original);
        };
    }

    private static Decision apply(FiscalDocument d,TransitionCommand c,DocumentState next) {
        var messages=c.messages().isEmpty()?d.sriMessages():c.messages();
        return new Decision(DecisionKind.APPLY,new FiscalDocument(d.identity(),d.snapshot(),next,d.version()+1,
                d.acceptedAt(),c.at(),messages,next==AUTHORIZED?c.authorization():null));
    }
    private static Decision noop(FiscalDocument d) { return new Decision(DecisionKind.NO_OP,d); }
    private static Decision invalid(FiscalDocument d) { return new Decision(DecisionKind.INVALID,d); }
}
