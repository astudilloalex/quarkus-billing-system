package com.astudillo.billing.event.adapter.persistence;

import com.astudillo.billing.event.domain.DocumentEvent;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="document_events",schema="billing")
public class DocumentEventEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="document_id",updatable=false) public UUID documentId;
    @Column(name="document_version",updatable=false) public long documentVersion;
    @Column(updatable=false) public long position;
    @Column(name="event_type",updatable=false) public String type;
    @Column(name="occurred_at",updatable=false) public Instant occurredAt;
    @Column(updatable=false) public byte[] payload;
    protected DocumentEventEntity(){}
    DocumentEventEntity(DocumentEvent event,long version){
        id=event.id();tenantId=event.tenantId();documentId=event.documentId();
        documentVersion=version;position=event.position();type=event.type();
        occurredAt=event.occurredAt();payload=event.payload();
    }
    DocumentEvent toDomain(){return new DocumentEvent(id,tenantId,documentId,position,type,occurredAt,payload);}
}
