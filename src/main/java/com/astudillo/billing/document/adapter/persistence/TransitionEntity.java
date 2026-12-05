package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.shared.adapter.observability.CorrelationContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="document_transitions",schema="billing")
public class TransitionEntity {
    @Id public UUID id;
    @Column(name="tenant_id") public UUID tenantId;
    @Column(name="document_id") public UUID documentId;
    public long version;
    @Enumerated(EnumType.STRING) @Column(name="previous_status") public DocumentState previous;
    @Enumerated(EnumType.STRING) @Column(name="new_status") public DocumentState current;
    public String actor;
    public String source;
    @Column(name="correlation_id",updatable=false) public UUID correlationId;
    @Column(name="occurred_at") public Instant occurredAt;
    @Column(name="sri_messages") public String messagesJson;
    @Column(name="local_reason",updatable=false) public String localReason;

    protected TransitionEntity() {}
    TransitionEntity(DocumentTransition event,ObjectMapper mapper) {
        id=event.id();tenantId=event.tenantId();documentId=event.documentId();version=event.version();
        previous=event.previous();current=event.current();actor=event.actor();source=event.source();
        correlationId=CorrelationContext.current();occurredAt=event.occurredAt();messagesJson=DocumentJson.write(mapper,event.messages());localReason=event.localReason();
    }
    DocumentTransition toDomain(ObjectMapper mapper) {
        return new DocumentTransition(id,tenantId,documentId,version,previous,current,actor,source,occurredAt,DocumentJson.messages(mapper,messagesJson),localReason);
    }
}
