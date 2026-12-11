ALTER TABLE billing.issuers ADD CONSTRAINT uq_issuer_physical_identity UNIQUE (tenant_id, id, tax_id);
ALTER TABLE billing.establishments ADD CONSTRAINT uq_establishment_ancestry UNIQUE (tenant_id, issuer_id, id, code);
ALTER TABLE billing.emission_points ADD CONSTRAINT uq_point_ancestry UNIQUE (tenant_id, establishment_id, id, code);

CREATE TABLE billing.fiscal_sequences (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    issuer_id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    emission_point_id uuid NOT NULL,
    issuer_tax_id varchar(13) NOT NULL CHECK (issuer_tax_id ~ '^[0-9]{13}$'),
    establishment_code varchar(3) NOT NULL CHECK (establishment_code ~ '^[0-9]{3}$'),
    emission_point_code varchar(3) NOT NULL CHECK (emission_point_code ~ '^[0-9]{3}$'),
    document_type varchar(30) NOT NULL CHECK (document_type IN ('INVOICE','CREDIT_NOTE','DEBIT_NOTE','WITHHOLDING_CERTIFICATE','DISPATCH_GUIDE')),
    environment varchar(20) NOT NULL CHECK (environment IN ('TEST','PRODUCTION')),
    last_used integer NOT NULL CHECK (last_used BETWEEN 0 AND 999999999),
    FOREIGN KEY (tenant_id, issuer_id, issuer_tax_id) REFERENCES billing.issuers(tenant_id, id, tax_id),
    FOREIGN KEY (tenant_id, issuer_id, establishment_id, establishment_code)
        REFERENCES billing.establishments(tenant_id, issuer_id, id, code),
    FOREIGN KEY (tenant_id, establishment_id, emission_point_id, emission_point_code)
        REFERENCES billing.emission_points(tenant_id, establishment_id, id, code),
    CONSTRAINT uq_sequence_logical UNIQUE (tenant_id, issuer_id, establishment_id, emission_point_id, document_type, environment),
    CONSTRAINT uq_sequence_physical UNIQUE (environment, issuer_tax_id, establishment_code, emission_point_code, document_type)
);
GRANT SELECT, INSERT ON billing.fiscal_sequences TO billing_runtime;
GRANT UPDATE (last_used) ON billing.fiscal_sequences TO billing_runtime;

-- Prevent even an accidental direct runtime UPDATE from rewinding a committed series.
CREATE FUNCTION billing.reject_sequence_rewind() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.last_used < OLD.last_used THEN
        RAISE EXCEPTION 'Fiscal sequence cannot decrease' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER no_sequence_rewind BEFORE UPDATE OF last_used ON billing.fiscal_sequences
FOR EACH ROW EXECUTE FUNCTION billing.reject_sequence_rewind();
