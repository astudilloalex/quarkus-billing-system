-- Each tenant's head row serializes event appends until the producing transaction commits.
CREATE TABLE billing.tenant_event_heads (
    tenant_id uuid PRIMARY KEY REFERENCES billing.tenants(id),
    position bigint NOT NULL CHECK (position >= 0)
);
CREATE TABLE billing.document_events (
    id uuid PRIMARY KEY REFERENCES billing.document_transitions(id),
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL,
    document_version bigint NOT NULL,
    position bigint NOT NULL CHECK (position > 0),
    event_type varchar(40) NOT NULL CHECK (event_type IN (
        'document.queued','document.processing','document.received','document.authorized',
        'document.rejected','document.review-required','document.cancelled')),
    occurred_at timestamptz NOT NULL,
    payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 2048),
    FOREIGN KEY (tenant_id,document_id,document_version)
        REFERENCES billing.document_transitions(tenant_id,document_id,version),
    UNIQUE (tenant_id,id),
    UNIQUE (tenant_id,position),
    UNIQUE (tenant_id,document_id,document_version)
);
-- Preexisting transitions did not record a durable commit position. Establish
-- a deterministic historical prefix during the exclusive migration; live
-- positions thereafter are serialized in the producing transaction.
INSERT INTO billing.document_events (id,tenant_id,document_id,document_version,position,event_type,occurred_at,payload)
SELECT t.id,t.tenant_id,t.document_id,t.version,
    row_number() OVER (PARTITION BY t.tenant_id ORDER BY t.occurred_at,t.document_id,t.version),
    'document.'||replace(lower(t.new_status),'_','-'),t.occurred_at,
    convert_to(json_build_object(
        'schemaVersion',1,'eventId',t.id,'type','document.'||replace(lower(t.new_status),'_','-'),
        'occurredAt',to_char(t.occurred_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
        'documentId',t.document_id,'issuerId',d.issuer_id,'documentType',d.document_type,'status',t.new_status
    )::text,'UTF8')
FROM billing.document_transitions t
JOIN billing.fiscal_documents d ON d.tenant_id=t.tenant_id AND d.id=t.document_id;
INSERT INTO billing.tenant_event_heads (tenant_id,position)
SELECT tenant_id,max(position) FROM billing.document_events GROUP BY tenant_id;

CREATE TABLE billing.webhook_subscriptions (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES billing.tenants(id),
    name varchar(100) NOT NULL CHECK (length(btrim(name)) > 0),
    url varchar(2048) NOT NULL,
    event_types text NOT NULL CHECK (jsonb_typeof(event_types::jsonb)='array' AND jsonb_array_length(event_types::jsonb)>0),
    issuer_id uuid,
    enabled boolean NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    secret_version uuid NOT NULL,
    secret_nonce bytea NOT NULL CHECK (octet_length(secret_nonce)=12),
    secret_ciphertext bytea NOT NULL CHECK (octet_length(secret_ciphertext)>16),
    UNIQUE (tenant_id,id),
    FOREIGN KEY (tenant_id,issuer_id) REFERENCES billing.issuers(tenant_id,id)
);
CREATE INDEX webhook_subscriptions_enabled ON billing.webhook_subscriptions(tenant_id,id) WHERE enabled;

ALTER TABLE billing.billing_jobs DROP CONSTRAINT billing_jobs_kind_check;
ALTER TABLE billing.billing_jobs ADD CONSTRAINT billing_jobs_kind_check
    CHECK (kind IN ('ISSUANCE','AUTHORIZATION_LOOKUP','RIDE_RENDER','WEBHOOK_DELIVERY'));
ALTER TABLE billing.billing_jobs ADD CONSTRAINT uq_job_tenant_id UNIQUE (tenant_id,id);

CREATE TABLE billing.webhook_deliveries (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    subscription_id uuid NOT NULL,
    event_id uuid NOT NULL,
    job_id uuid NOT NULL,
    created_at timestamptz NOT NULL,
    UNIQUE (tenant_id,id),
    UNIQUE (tenant_id,subscription_id,event_id),
    UNIQUE (tenant_id,job_id),
    FOREIGN KEY (tenant_id,subscription_id) REFERENCES billing.webhook_subscriptions(tenant_id,id),
    FOREIGN KEY (tenant_id,event_id) REFERENCES billing.document_events(tenant_id,id),
    FOREIGN KEY (tenant_id,job_id) REFERENCES billing.billing_jobs(tenant_id,id)
);
CREATE INDEX webhook_deliveries_scope ON billing.webhook_deliveries(tenant_id,subscription_id,id);
CREATE TABLE billing.webhook_attempts (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    delivery_id uuid NOT NULL,
    attempt_number integer NOT NULL CHECK (attempt_number>0),
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    outcome varchar(24) NOT NULL CHECK (outcome IN ('STARTED','ABANDONED','SUCCEEDED','RETRYABLE','TERMINAL','DISABLED','LOCAL_FAILURE')),
    http_code integer CHECK (http_code BETWEEN 100 AND 599),
    CHECK ((outcome='STARTED')=(finished_at IS NULL)),
    FOREIGN KEY (tenant_id,delivery_id) REFERENCES billing.webhook_deliveries(tenant_id,id),
    UNIQUE (tenant_id,delivery_id,attempt_number)
);

GRANT SELECT,INSERT ON billing.tenant_event_heads,billing.document_events,billing.webhook_subscriptions,
    billing.webhook_deliveries,billing.webhook_attempts TO billing_runtime;
GRANT UPDATE (position) ON billing.tenant_event_heads TO billing_runtime;
GRANT UPDATE (name,url,event_types,issuer_id,enabled,updated_at,secret_version,secret_nonce,secret_ciphertext)
    ON billing.webhook_subscriptions TO billing_runtime;
GRANT UPDATE (finished_at,outcome,http_code) ON billing.webhook_attempts TO billing_runtime;
