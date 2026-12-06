package com.astudillo.billing.webhook.adapter.persistence;

import com.astudillo.billing.webhook.domain.WebhookDelivery;
import com.astudillo.billing.webhook.domain.WebhookDelivery.Outcome;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="webhook_attempts",schema="billing")
public class WebhookAttemptEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="delivery_id",updatable=false) public UUID deliveryId;
    @Column(name="attempt_number",updatable=false) public int attemptNumber;
    @Column(name="started_at",updatable=false) public Instant startedAt;
    @Column(name="finished_at") public Instant finishedAt;
    @Enumerated(EnumType.STRING) public Outcome outcome;
    @Column(name="http_code") public Integer httpCode;
    protected WebhookAttemptEntity(){}
    WebhookAttemptEntity(UUID tenant,UUID delivery,int number,Instant at,Outcome outcome){
        id=UUID.randomUUID();tenantId=tenant;deliveryId=delivery;attemptNumber=number;startedAt=at;
        this.outcome=outcome;finishedAt=outcome==Outcome.STARTED?null:at;
    }
    WebhookDelivery.Attempt toDomain(){return new WebhookDelivery.Attempt(attemptNumber,startedAt,finishedAt,outcome,httpCode);}
}
