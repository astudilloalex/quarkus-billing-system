ALTER TABLE billing.billing_jobs DROP CONSTRAINT billing_jobs_kind_check;
ALTER TABLE billing.billing_jobs ADD CONSTRAINT billing_jobs_kind_check
    CHECK (kind IN ('ISSUANCE','AUTHORIZATION_LOOKUP','RIDE_RENDER'));
