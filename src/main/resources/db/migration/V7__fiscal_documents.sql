CREATE TABLE billing.fiscal_documents (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    issuer_id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    emission_point_id uuid NOT NULL,
    issuer_tax_id varchar(13) NOT NULL,
    establishment_code varchar(3) NOT NULL,
    emission_point_code varchar(3) NOT NULL,
    document_type varchar(30) NOT NULL CHECK (document_type IN ('INVOICE','CREDIT_NOTE','DEBIT_NOTE','DISPATCH_GUIDE','WITHHOLDING_CERTIFICATE')),
    environment varchar(20) NOT NULL CHECK (environment IN ('TEST','PRODUCTION')),
    issue_date date NOT NULL,
    sequence varchar(9) NOT NULL CHECK (sequence ~ '^[0-9]{9}$' AND sequence <> '000000000'),
    access_key varchar(49) NOT NULL UNIQUE CHECK (access_key ~ '^[0-9]{49}$'),
    numeric_code varchar(8) NOT NULL CHECK (numeric_code ~ '^[0-9]{8}$'),
    schema_version varchar(20) NOT NULL,
    snapshot text NOT NULL CHECK (jsonb_typeof(snapshot::jsonb) = 'object'),
    status varchar(30) NOT NULL CHECK (status IN ('QUEUED','PROCESSING','RECEIVED','AUTHORIZED','REJECTED','REVIEW_REQUIRED','CANCELLED')),
    version bigint NOT NULL CHECK (version >= 0),
    accepted_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    sri_messages text NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(sri_messages::jsonb) = 'array'),
    authorization_number text,
    authorization_at timestamptz,
    authorization_offset_seconds integer,
    CHECK ((authorization_number IS NOT NULL) = (authorization_at IS NOT NULL)),
    CHECK ((authorization_at IS NOT NULL) = (authorization_offset_seconds IS NOT NULL)),
    CHECK ((status='AUTHORIZED') = (authorization_number IS NOT NULL)),
    FOREIGN KEY (tenant_id, issuer_id, issuer_tax_id) REFERENCES billing.issuers(tenant_id, id, tax_id),
    FOREIGN KEY (tenant_id, issuer_id, establishment_id, establishment_code) REFERENCES billing.establishments(tenant_id, issuer_id, id, code),
    FOREIGN KEY (tenant_id, establishment_id, emission_point_id, emission_point_code) REFERENCES billing.emission_points(tenant_id, establishment_id, id, code),
    CONSTRAINT uq_document_tenant_id UNIQUE (tenant_id,id),
    CONSTRAINT uq_document_scoped_number UNIQUE (tenant_id,issuer_id,establishment_id,emission_point_id,document_type,environment,sequence)
);
CREATE INDEX fiscal_documents_scope_status ON billing.fiscal_documents (tenant_id,status,id);
CREATE TABLE billing.document_transitions (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL,
    version bigint NOT NULL,
    previous_status varchar(30),
    new_status varchar(30) NOT NULL,
    actor text NOT NULL,
    source text NOT NULL,
    occurred_at timestamptz NOT NULL,
    sri_messages text NOT NULL CHECK (jsonb_typeof(sri_messages::jsonb) = 'array'),
    FOREIGN KEY (tenant_id,document_id) REFERENCES billing.fiscal_documents(tenant_id,id),
    UNIQUE (tenant_id,document_id,version)
);
GRANT SELECT, INSERT ON billing.fiscal_documents,billing.document_transitions TO billing_runtime;
GRANT UPDATE (status,version,updated_at,sri_messages,authorization_number,authorization_at,authorization_offset_seconds)
ON billing.fiscal_documents TO billing_runtime;
