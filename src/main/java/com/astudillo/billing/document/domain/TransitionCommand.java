package com.astudillo.billing.document.domain;

import java.time.Instant;
import java.util.*;

public record TransitionCommand(Signal signal,String evidenceAccessKey,AuthorizationEvidence authorization,
                                List<SriMessage> messages,String actor,String source,Instant at) {
    public enum Signal { CLAIM, CANCEL_LOCAL, RECEIPT_CONFIRMED, DEFINITIVE_REFUSAL,
                         AUTHORIZATION_CONFIRMED, EXHAUSTED_OR_AMBIGUOUS, NO_NEW_EVIDENCE }
    public TransitionCommand {
        Objects.requireNonNull(signal); Objects.requireNonNull(at);
        messages=List.copyOf(messages);
        if(actor==null || actor.isBlank() || source==null || source.isBlank())
            throw new IllegalArgumentException("Transition actor and source are required.");
    }
}
