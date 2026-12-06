package com.astudillo.billing.email.adapter.persistence;

import com.astudillo.billing.email.domain.EmailDelivery;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="email_deliveries",schema="billing")
public class EmailDeliveryEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="document_id",updatable=false) public UUID documentId;
    @Column(name="job_id",updatable=false) public UUID jobId;
    @Column(name="idempotency_hash",updatable=false) public String idempotencyHash;
    @Column(name="message_id",updatable=false) public String messageId;
    @Enumerated(EnumType.STRING) public EmailDelivery.Status status;
    @Column(name="attempt_count") public int attempts;
    @Column(name="created_at",updatable=false) public Instant createdAt;
    @Column(name="updated_at") public Instant updatedAt;
    @Column(name="last_attempt_at") public Instant lastAttemptAt;
    @Column(name="sent_at") public Instant sentAt;
    @Column(name="send_token") public UUID sendToken;
    @Column(name="send_started_at") public Instant sendStartedAt;
    protected EmailDeliveryEntity(){}
    EmailDeliveryEntity(EmailDelivery value){
        id=value.id();tenantId=value.tenantId();documentId=value.documentId();jobId=value.jobId();
        idempotencyHash=value.idempotencyHash();messageId=value.messageId();createdAt=value.createdAt();apply(value);
    }
    void apply(EmailDelivery value){
        status=value.status();attempts=value.attempts();updatedAt=value.updatedAt();lastAttemptAt=value.lastAttemptAt();
        sentAt=value.sentAt();sendToken=value.sendToken();sendStartedAt=value.sendStartedAt();
    }
    EmailDelivery toDomain(){
        return new EmailDelivery(id,tenantId,documentId,jobId,idempotencyHash,messageId,status,attempts,createdAt,updatedAt,lastAttemptAt,
                sentAt,sendToken,sendStartedAt);
    }
}
