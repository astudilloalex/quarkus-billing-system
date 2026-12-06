package com.astudillo.billing.document.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DocumentTransition(UUID id,UUID tenantId,UUID documentId,long version,DocumentState previous,
                                 DocumentState current,String actor,String source,Instant occurredAt,List<SriMessage> messages,String localReason) {
    public DocumentTransition { messages=List.copyOf(messages); }

    public static DocumentTransition accepted(FiscalDocument document,String actor,String source) {
        return new DocumentTransition(UUID.randomUUID(),document.identity().series().tenantId(),document.identity().id(),
                0,null,DocumentState.QUEUED,actor,source,document.acceptedAt(),List.of(),null);
    }

    public static DocumentTransition changed(FiscalDocument before,FiscalDocument after,TransitionCommand command) {
        return new DocumentTransition(UUID.randomUUID(),after.identity().series().tenantId(),after.identity().id(),
                after.version(),before.state(),after.state(),command.actor(),command.source(),command.at(),command.messages(),command.localReason());
    }
}
