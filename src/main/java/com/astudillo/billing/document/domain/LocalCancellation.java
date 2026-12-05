package com.astudillo.billing.document.domain;

import java.time.Instant;

/** Original local event, never a statement of fiscal annulment. */
public record LocalCancellation(Instant cancelledAt,String reason,String actor) {
    public static LocalCancellation from(DocumentTransition event){
        if(event.current()!=DocumentState.CANCELLED)throw new IllegalArgumentException("Not a cancellation event.");
        return new LocalCancellation(event.occurredAt(),event.localReason(),event.actor());
    }
}
