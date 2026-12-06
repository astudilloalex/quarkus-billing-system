package com.astudillo.billing.job.domain;

import java.time.Instant;
import java.util.UUID;

public record BillingJob(UUID id,UUID tenantId,UUID documentId,JobKind kind,String businessKey,JobStatus status,
                         int attemptCount,int failureCount,Instant dueAt,UUID claimToken,Instant leaseUntil,
                         FailureCategory lastFailure,UUID correlationId) {}
