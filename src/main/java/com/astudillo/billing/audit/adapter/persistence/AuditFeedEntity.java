package com.astudillo.billing.audit.adapter.persistence;

import com.astudillo.billing.audit.domain.AuditEvent;
import com.astudillo.billing.audit.domain.AuditEvent.*;
import com.astudillo.billing.document.domain.DocumentState;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import java.time.Instant;
import java.util.UUID;

@Entity @Immutable
@Table(name="audit_feed",schema="billing")
public class AuditFeedEntity {
    @Id public UUID id;
    @Column(name="tenant_id") public UUID tenantId;
    @Column(name="occurred_at") public Instant occurredAt;
    public String actor;
    @Enumerated(EnumType.STRING) public Action action;
    @Enumerated(EnumType.STRING) @Column(name="resource_type") public ResourceType resourceType;
    @Column(name="resource_id") public UUID resourceId;
    @Column(name="correlation_id") public UUID correlationId;
    @Enumerated(EnumType.STRING) @Column(name="previous_status") public DocumentState previousStatus;
    @Enumerated(EnumType.STRING) @Column(name="new_status") public DocumentState newStatus;
    protected AuditFeedEntity(){}
    AuditEvent toDomain(){return new AuditEvent(id,tenantId,occurredAt,actor,action,resourceType,resourceId,correlationId,previousStatus,newStatus);}
}
