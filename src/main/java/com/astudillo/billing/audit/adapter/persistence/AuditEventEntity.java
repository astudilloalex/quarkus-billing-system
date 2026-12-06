package com.astudillo.billing.audit.adapter.persistence;

import com.astudillo.billing.audit.domain.AuditEvent;
import com.astudillo.billing.audit.domain.AuditEvent.*;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="audit_events",schema="billing")
public class AuditEventEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="occurred_at",updatable=false) public Instant occurredAt;
    @Column(updatable=false) public String actor;
    @Enumerated(EnumType.STRING) @Column(updatable=false) public Action action;
    @Enumerated(EnumType.STRING) @Column(name="resource_type",updatable=false) public ResourceType resourceType;
    @Column(name="resource_id",updatable=false) public UUID resourceId;
    @Column(name="correlation_id",updatable=false) public UUID correlationId;
    protected AuditEventEntity(){}
    AuditEventEntity(AuditEvent value){
        id=value.id();tenantId=value.tenantId();occurredAt=value.occurredAt();actor=value.actor();action=value.action();
        resourceType=value.resourceType();resourceId=value.resourceId();correlationId=value.correlationId();
    }
}
