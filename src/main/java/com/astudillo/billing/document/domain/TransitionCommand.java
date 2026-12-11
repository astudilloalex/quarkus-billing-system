package com.astudillo.billing.document.domain;

import java.time.Instant;
import java.util.*;

public record TransitionCommand(Signal signal,String evidenceAccessKey,AuthorizationEvidence authorization,
                                List<SriMessage> messages,String actor,String source,Instant at,String localReason) {
    public TransitionCommand(Signal signal,String evidenceAccessKey,AuthorizationEvidence authorization,
                             List<SriMessage> messages,String actor,String source,Instant at){
        this(signal,evidenceAccessKey,authorization,messages,actor,source,at,null);
    }
    public enum Signal { CLAIM, CANCEL_LOCAL, RETRY_ISSUANCE, RECEIPT_CONFIRMED, DEFINITIVE_REFUSAL,
                         AUTHORIZATION_CONFIRMED, EXHAUSTED_OR_AMBIGUOUS, NO_NEW_EVIDENCE }
    public TransitionCommand {
        Objects.requireNonNull(signal); Objects.requireNonNull(at);
        messages=List.copyOf(messages);
        if(actor==null || actor.isBlank() || source==null || source.isBlank())
            throw new IllegalArgumentException("Transition actor and source are required.");
        if(localReason!=null&&(signal!=Signal.CANCEL_LOCAL||localReason.isBlank()||
                localReason.codePointCount(0,localReason.length())>250))
            throw new IllegalArgumentException("Invalid local transition reason.");
    }
}
