package com.astudillo.billing.audit.domain;

import com.astudillo.billing.document.domain.DocumentState;
import java.time.Instant;
import java.util.UUID;

public record AuditEvent(UUID id,UUID tenantId,Instant occurredAt,String actor,Action action,ResourceType resourceType,
                         UUID resourceId,UUID correlationId,DocumentState previousStatus,DocumentState newStatus){
    public enum Action { DOCUMENT_TRANSITION, ISSUER_CREATED, ISSUER_UPDATED, CERTIFICATE_ACTIVATED,
        CERTIFICATE_DEACTIVATED, WEBHOOK_CREATED, WEBHOOK_UPDATED, WEBHOOK_DISABLED, WEBHOOK_SECRET_ROTATED }
    public enum ResourceType { DOCUMENT,ISSUER,CERTIFICATE,WEBHOOK }
}
