ALTER TABLE billing.billing_jobs DROP CONSTRAINT billing_jobs_kind_check;
ALTER TABLE billing.billing_jobs ADD CONSTRAINT billing_jobs_kind_check
    CHECK (kind IN ('ISSUANCE','AUTHORIZATION_LOOKUP','RIDE_RENDER','WEBHOOK_DELIVERY','EMAIL_DELIVERY'));

CREATE TABLE billing.email_deliveries (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL,
    job_id uuid NOT NULL,
    idempotency_hash varchar(64) NOT NULL CHECK (idempotency_hash ~ '^[0-9a-f]{64}$'),
    message_id varchar(254) NOT NULL UNIQUE,
    status varchar(20) NOT NULL CHECK (status IN ('QUEUED','SENT','FAILED','REVIEW_REQUIRED')),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count>=0),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    last_attempt_at timestamptz,
    sent_at timestamptz,
    send_token uuid,
    send_started_at timestamptz,
    CHECK ((send_token IS NULL)=(send_started_at IS NULL)),
    CHECK ((status='SENT')=(sent_at IS NOT NULL)),
    CHECK ((attempt_count=0)=(last_attempt_at IS NULL)),
    UNIQUE (tenant_id,document_id,id),
    UNIQUE (tenant_id,document_id,idempotency_hash),
    UNIQUE (tenant_id,job_id),
    FOREIGN KEY (tenant_id,document_id) REFERENCES billing.fiscal_documents(tenant_id,id),
    FOREIGN KEY (tenant_id,job_id) REFERENCES billing.billing_jobs(tenant_id,id)
);
GRANT SELECT,INSERT ON billing.email_deliveries TO billing_runtime;
GRANT UPDATE (status,attempt_count,updated_at,last_attempt_at,sent_at,send_token,send_started_at)
    ON billing.email_deliveries TO billing_runtime;
