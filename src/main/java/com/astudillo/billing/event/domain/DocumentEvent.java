package com.astudillo.billing.event.domain;

import java.time.Instant;
import java.util.UUID;

/** Immutable persisted transport bytes and their tenant-local cursor. */
public record DocumentEvent(UUID id,UUID tenantId,UUID documentId,long position,String type,Instant occurredAt,byte[] payload){
    public DocumentEvent{payload=payload.clone();}
    @Override public byte[] payload(){return payload.clone();}
}
