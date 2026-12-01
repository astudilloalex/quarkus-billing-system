CREATE TABLE billing.billing_jobs (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL,
    kind varchar(30) NOT NULL CHECK (kind IN ('ISSUANCE','AUTHORIZATION_LOOKUP')),
    business_key varchar(150) NOT NULL CHECK (length(btrim(business_key)) > 0),
    status varchar(20) NOT NULL CHECK (status IN ('QUEUED','CLAIMED','COMPLETED','FAILED','EXHAUSTED')),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    failure_count integer NOT NULL DEFAULT 0 CHECK (failure_count >= 0 AND failure_count <= attempt_count),
    due_at timestamptz NOT NULL,
    claim_token uuid,
    lease_until timestamptz,
    last_failure varchar(30) CHECK (last_failure IN ('TRANSPORT','PROTOCOL','LOCAL_PREPARATION','INFRASTRUCTURE','HANDLER_FAILURE')),
    CHECK ((status='CLAIMED') = (claim_token IS NOT NULL)),
    CHECK ((claim_token IS NULL) = (lease_until IS NULL)),
    FOREIGN KEY (tenant_id,document_id) REFERENCES billing.fiscal_documents(tenant_id,id)
);
CREATE UNIQUE INDEX uq_billing_jobs_outstanding ON billing.billing_jobs (tenant_id,kind,business_key)
    WHERE status IN ('QUEUED','CLAIMED');
CREATE INDEX billing_jobs_due ON billing.billing_jobs (kind,due_at,id) WHERE status='QUEUED';
CREATE INDEX billing_jobs_lease ON billing.billing_jobs (kind,lease_until,id) WHERE status='CLAIMED';
GRANT SELECT, INSERT ON billing.billing_jobs TO billing_runtime;
GRANT UPDATE (status,attempt_count,failure_count,due_at,claim_token,lease_until,last_failure)
    ON billing.billing_jobs TO billing_runtime;
