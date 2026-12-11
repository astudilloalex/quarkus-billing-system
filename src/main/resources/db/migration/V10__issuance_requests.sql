-- Reserve the idempotency key before allocating a fiscal number. The
-- deferred foreign key lets the same transaction create its document.
ALTER TABLE billing.fiscal_documents
    ADD CONSTRAINT uq_document_issuance_scope UNIQUE (tenant_id,issuer_id,document_type,id);
ALTER TABLE billing.signing_certificates
    ADD CONSTRAINT uq_certificate_issuance_scope UNIQUE (tenant_id,issuer_id,id);

CREATE TABLE billing.issuance_keys (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    issuer_id uuid NOT NULL,
    document_type varchar(30) NOT NULL,
    key_sha256 varchar(64) NOT NULL CHECK (key_sha256 ~ '^[a-f0-9]{64}$'),
    fingerprint_sha256 varchar(64) NOT NULL CHECK (fingerprint_sha256 ~ '^[a-f0-9]{64}$'),
    document_id uuid NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT uq_issuance_key_scope UNIQUE (tenant_id,issuer_id,document_type,key_sha256),
    CONSTRAINT uq_issuance_document UNIQUE (tenant_id,document_id),
    FOREIGN KEY (tenant_id,issuer_id,document_type,document_id)
        REFERENCES billing.fiscal_documents(tenant_id,issuer_id,document_type,id)
        DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE billing.document_issuance (
    document_id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    issuer_id uuid NOT NULL,
    document_type varchar(30) NOT NULL,
    certificate_id uuid NOT NULL,
    reception_started_at timestamptz,
    reception_token uuid,
    phase varchar(30) NOT NULL CHECK (phase IN ('NOT_STARTED','MARKED','RECEIVED','RETURNED','UNCERTAIN','LOCAL_FAILURE')),
    review_reason varchar(60),
    reception_messages text NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(reception_messages::jsonb)='array'),
    updated_at timestamptz NOT NULL,
    CHECK ((reception_started_at IS NULL) = (reception_token IS NULL)),
    CHECK ((phase IN ('NOT_STARTED','LOCAL_FAILURE')) = (reception_started_at IS NULL)),
    FOREIGN KEY (tenant_id,document_id) REFERENCES billing.issuance_keys(tenant_id,document_id),
    FOREIGN KEY (tenant_id,issuer_id,document_type,document_id)
        REFERENCES billing.fiscal_documents(tenant_id,issuer_id,document_type,id),
    FOREIGN KEY (tenant_id,issuer_id,certificate_id)
        REFERENCES billing.signing_certificates(tenant_id,issuer_id,id)
);

CREATE INDEX issuance_recovery_scope ON billing.document_issuance(tenant_id,phase,reception_started_at);
GRANT SELECT, INSERT ON billing.issuance_keys,billing.document_issuance TO billing_runtime;
GRANT UPDATE (reception_started_at,reception_token,phase,review_reason,reception_messages,updated_at)
    ON billing.document_issuance TO billing_runtime;
