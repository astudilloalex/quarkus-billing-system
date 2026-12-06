-- A separate, persisted polling cycle per durable lookup job.
-- A manual reconciliation after a completed cycle gets a new job and budget.
ALTER TABLE billing.billing_jobs
    ADD CONSTRAINT uq_billing_job_document_scope UNIQUE (tenant_id,document_id,id);

CREATE TABLE billing.authorization_lookup_progress (
    job_id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL,
    started_at timestamptz NOT NULL,
    requested_by text NOT NULL CHECK (length(btrim(requested_by)) > 0),
    last_attempt_at timestamptz,
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    last_outcome varchar(40) NOT NULL CHECK (last_outcome IN (
        'QUEUED','PENDING','AUTHORIZED','REJECTED','IDENTITY_MISMATCH',
        'INCOMPLETE_FINAL','CONFLICTING_FINALS','UNRECOGNIZED','ARTIFACT_CONFLICT',
        'ATTEMPT_LIMIT','ELAPSED_LIMIT','TRANSPORT_FAILURE','PROTOCOL_FAILURE',
        'LOCAL_FAILURE','TECHNICAL_EXHAUSTED')),
    updated_at timestamptz NOT NULL,
    CHECK ((attempt_count=0) = (last_attempt_at IS NULL)),
    FOREIGN KEY (tenant_id,document_id,job_id)
        REFERENCES billing.billing_jobs(tenant_id,document_id,id)
);
CREATE INDEX authorization_lookup_document_history
    ON billing.authorization_lookup_progress(tenant_id,document_id,started_at DESC,job_id);
GRANT SELECT, INSERT ON billing.authorization_lookup_progress TO billing_runtime;
GRANT UPDATE (last_attempt_at,attempt_count,last_outcome,updated_at)
    ON billing.authorization_lookup_progress TO billing_runtime;
