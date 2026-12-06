CREATE TABLE billing.issuers (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES billing.tenants(id),
    tax_id varchar(13) NOT NULL CHECK (tax_id ~ '^[0-9]{13}$'),
    legal_name varchar(300) NOT NULL CHECK (length(btrim(legal_name)) > 0),
    trade_name varchar(300),
    head_office_address text NOT NULL CHECK (length(btrim(head_office_address)) > 0),
    accounting_required boolean NOT NULL DEFAULT false,
    special_taxpayer_number varchar(20),
    withholding_agent_code varchar(5),
    rimpe_taxpayer boolean NOT NULL DEFAULT false,
    environment varchar(20) NOT NULL DEFAULT 'TEST' CHECK (environment IN ('TEST', 'PRODUCTION')),
    status varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT uq_issuers_tenant_tax_id UNIQUE (tenant_id, tax_id),
    CONSTRAINT uq_issuers_tenant_id UNIQUE (tenant_id, id)
);
CREATE INDEX issuers_tenant_status_id ON billing.issuers (tenant_id, status, id);
GRANT SELECT, INSERT ON billing.issuers TO billing_runtime;
GRANT UPDATE (legal_name, trade_name, head_office_address, accounting_required, special_taxpayer_number,
              withholding_agent_code, rimpe_taxpayer, environment, status, updated_at)
ON billing.issuers TO billing_runtime;
