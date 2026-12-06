package com.astudillo.billing.webhook.adapter.persistence;

import com.astudillo.billing.webhook.domain.WebhookDelivery;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="webhook_deliveries",schema="billing")
public class WebhookDeliveryEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="subscription_id",updatable=false) public UUID subscriptionId;
    @Column(name="event_id",updatable=false) public UUID eventId;
    @Column(name="job_id",updatable=false) public UUID jobId;
    @Column(name="created_at",updatable=false) public Instant createdAt;
    protected WebhookDeliveryEntity(){}
    WebhookDeliveryEntity(WebhookDelivery value){
        id=value.id();tenantId=value.tenantId();subscriptionId=value.subscriptionId();
        eventId=value.eventId();jobId=value.jobId();createdAt=value.createdAt();
    }
    WebhookDelivery toDomain(){return new WebhookDelivery(id,tenantId,subscriptionId,eventId,jobId,createdAt);}
}
