package com.astudillo.billing.webhook.domain;

import java.time.Instant;
import java.util.UUID;

public record WebhookDelivery(UUID id,UUID tenantId,UUID subscriptionId,UUID eventId,UUID jobId,Instant createdAt){
    public enum Outcome { STARTED,ABANDONED,SUCCEEDED,RETRYABLE,TERMINAL,DISABLED,LOCAL_FAILURE }
    public record Attempt(int number,Instant startedAt,Instant finishedAt,Outcome outcome,Integer httpCode){}
    public record Summary(UUID id,UUID eventId,String status,int attemptCount,int failureCount,Instant createdAt,
                          Instant dueAt,Instant lastAttemptAt,Instant lastFinishedAt,Integer httpCode){}
}
