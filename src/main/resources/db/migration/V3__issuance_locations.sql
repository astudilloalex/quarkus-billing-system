CREATE TABLE billing.establishments (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    issuer_id uuid NOT NULL,
    code varchar(3) NOT NULL CHECK (code ~ '^[0-9]{3}$'),
    address text NOT NULL CHECK (length(btrim(address)) > 0),
    status varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    FOREIGN KEY (tenant_id, issuer_id) REFERENCES billing.issuers(tenant_id, id),
    CONSTRAINT uq_establishment_issuer_code UNIQUE (issuer_id, code),
    CONSTRAINT uq_establishment_tenant_id UNIQUE (tenant_id, id)
);
CREATE INDEX establishments_scope_status_id ON billing.establishments (tenant_id, issuer_id, status, id);

CREATE TABLE billing.emission_points (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    establishment_id uuid NOT NULL,
    code varchar(3) NOT NULL CHECK (code ~ '^[0-9]{3}$'),
    description varchar(100),
    status varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    FOREIGN KEY (tenant_id, establishment_id) REFERENCES billing.establishments(tenant_id, id),
    CONSTRAINT uq_emission_point_establishment_code UNIQUE (establishment_id, code),
    CONSTRAINT uq_emission_point_tenant_id UNIQUE (tenant_id, id)
);
CREATE INDEX emission_points_scope_status_id ON billing.emission_points (tenant_id, establishment_id, status, id);
GRANT SELECT, INSERT ON billing.establishments, billing.emission_points TO billing_runtime;
GRANT UPDATE (address, status, updated_at) ON billing.establishments TO billing_runtime;
GRANT UPDATE (description, status, updated_at) ON billing.emission_points TO billing_runtime;
