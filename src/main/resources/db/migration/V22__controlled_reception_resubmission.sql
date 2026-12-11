-- A recovery command owns one lookup cycle and at most one durable send permit.
-- Ordinary lookup cycles have no command key. Keep the original issuance marker intact.
ALTER TABLE billing.authorization_lookup_progress
    ADD COLUMN resend_key_sha256 varchar(64) CHECK (resend_key_sha256 ~ '^[a-f0-9]{64}$'),
    ADD COLUMN resend_token uuid,
    ADD COLUMN resend_started_at timestamptz,
    ADD COLUMN resend_attempt integer CHECK (resend_attempt BETWEEN 1 AND attempt_count),
    ADD COLUMN resend_messages text CHECK (jsonb_typeof(resend_messages::jsonb)='array'),
    ADD COLUMN resend_result varchar(32) CHECK (resend_result IN
        ('RECEIVED','DEFINITIVE_RETURN','RECEPTION_KEY_RECONCILIATION','RECEPTION_UNRECOGNIZED','RECEPTION_UNCERTAIN')),
    ADD COLUMN blocks_resend boolean NOT NULL DEFAULT false,
    ADD CHECK ((resend_token IS NULL) = (resend_started_at IS NULL)),
    ADD CHECK ((resend_token IS NULL) = (resend_attempt IS NULL)),
    ADD CHECK (resend_token IS NULL OR resend_key_sha256 IS NOT NULL),
    ADD CHECK (resend_result IS NULL OR resend_token IS NOT NULL);
CREATE UNIQUE INDEX lookup_resend_command ON billing.authorization_lookup_progress
    (tenant_id,document_id,resend_key_sha256) WHERE resend_key_sha256 IS NOT NULL;
CREATE INDEX lookup_resend_evidence ON billing.authorization_lookup_progress(tenant_id,document_id)
    WHERE blocks_resend;
-- Older cycles retain only their last classification. Preserve identifiable adverse evidence.
UPDATE billing.authorization_lookup_progress SET blocks_resend=true WHERE last_outcome IN
    ('AUTHORIZED','REJECTED','IDENTITY_MISMATCH','INCOMPLETE_FINAL','CONFLICTING_FINALS','UNRECOGNIZED','ARTIFACT_CONFLICT');
GRANT UPDATE (resend_token,resend_started_at,resend_attempt,resend_result,resend_messages,blocks_resend)
    ON billing.authorization_lookup_progress TO billing_runtime;
