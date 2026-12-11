-- A cancelled job is retired without claiming it or consuming its attempt budget.
ALTER TABLE billing.billing_jobs DROP CONSTRAINT billing_jobs_status_check;
ALTER TABLE billing.billing_jobs ADD CONSTRAINT billing_jobs_status_check
    CHECK (status IN ('QUEUED','CLAIMED','COMPLETED','FAILED','EXHAUSTED','CANCELLED'));

-- Local operator reason is distinct from SRI diagnostics. Older internal
-- transition fixtures may have no reason; the public command always supplies it.
ALTER TABLE billing.document_transitions ADD COLUMN local_reason varchar(250);
ALTER TABLE billing.document_transitions ADD CONSTRAINT document_transition_local_reason_check
    CHECK (local_reason IS NULL OR (new_status='CANCELLED' AND length(btrim(local_reason)) BETWEEN 1 AND 250));
