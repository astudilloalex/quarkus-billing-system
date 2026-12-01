CREATE TABLE billing.signing_certificates (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    issuer_id uuid NOT NULL,
    active boolean NOT NULL,
    subject text NOT NULL,
    serial_number text NOT NULL,
    valid_from timestamptz NOT NULL,
    valid_until timestamptz NOT NULL CHECK (valid_from <= valid_until),
    sha256_fingerprint varchar(64) NOT NULL CHECK (sha256_fingerprint ~ '^[a-f0-9]{64}$'),
    nonce bytea NOT NULL UNIQUE CHECK (octet_length(nonce) = 12),
    ciphertext bytea NOT NULL CHECK (octet_length(ciphertext) > 16),
    FOREIGN KEY (tenant_id, issuer_id) REFERENCES billing.issuers(tenant_id, id)
);
CREATE UNIQUE INDEX one_active_signer_per_issuer ON billing.signing_certificates (issuer_id) WHERE active;
CREATE INDEX signing_certificates_scope ON billing.signing_certificates (tenant_id, issuer_id, id);
GRANT SELECT, INSERT ON billing.signing_certificates TO billing_runtime;
GRANT UPDATE (active) ON billing.signing_certificates TO billing_runtime;
