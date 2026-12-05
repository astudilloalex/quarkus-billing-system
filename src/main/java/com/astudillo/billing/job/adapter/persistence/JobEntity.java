package com.astudillo.billing.job.adapter.persistence;

import com.astudillo.billing.job.domain.*;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="billing_jobs",schema="billing")
public class JobEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="document_id",updatable=false) public UUID documentId;
    @Enumerated(EnumType.STRING) @Column(updatable=false) public JobKind kind;
    @Column(name="business_key",updatable=false) public String businessKey;
    @Column(name="correlation_id",updatable=false) public UUID correlationId;
    @Enumerated(EnumType.STRING) public JobStatus status;
    @Column(name="attempt_count") public int attemptCount;
    @Column(name="failure_count") public int failureCount;
    @Column(name="due_at") public Instant dueAt;
    @Column(name="claim_token") public UUID claimToken;
    @Column(name="lease_until") public Instant leaseUntil;
    @Enumerated(EnumType.STRING) @Column(name="last_failure") public FailureCategory lastFailure;

    BillingJob toDomain() {
        return new BillingJob(id,tenantId,documentId,kind,businessKey,status,attemptCount,failureCount,dueAt,claimToken,leaseUntil,lastFailure,correlationId);
    }
}
