package com.astudillo.billing.reconciliation.adapter.persistence;

import com.astudillo.billing.reconciliation.domain.LookupProgress;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="authorization_lookup_progress",schema="billing")
public class LookupProgressEntity {
    @Id @Column(name="job_id") UUID jobId;
    @Column(name="tenant_id",updatable=false) UUID tenantId;
    @Column(name="document_id",updatable=false) UUID documentId;
    @Column(name="started_at",updatable=false) Instant startedAt;
    @Column(name="requested_by",updatable=false) String requestedBy;
    @Column(name="last_attempt_at") Instant lastAttemptAt;
    @Column(name="attempt_count") int attemptCount;
    @Enumerated(EnumType.STRING) @Column(name="last_outcome") LookupProgress.Outcome lastOutcome;
    @Column(name="updated_at") Instant updatedAt;

    LookupProgress toDomain(){
        return new LookupProgress(jobId,tenantId,documentId,startedAt,requestedBy,lastAttemptAt,attemptCount,lastOutcome,updatedAt);
    }
}
