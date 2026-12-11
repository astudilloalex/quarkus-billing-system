-- Newly enqueued work carries the inbound/parent job correlation, immutable
-- throughout its leases. Historical records receive opaque migration IDs.
ALTER TABLE billing.billing_jobs ADD COLUMN correlation_id uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE billing.document_transitions ADD COLUMN correlation_id uuid NOT NULL DEFAULT gen_random_uuid();

CREATE TABLE billing.audit_events (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES billing.tenants(id),
    occurred_at timestamptz NOT NULL,
    actor text NOT NULL CHECK (length(btrim(actor))>0),
    action varchar(40) NOT NULL CHECK (action IN ('ISSUER_CREATED','ISSUER_UPDATED','CERTIFICATE_ACTIVATED',
        'CERTIFICATE_DEACTIVATED','WEBHOOK_CREATED','WEBHOOK_UPDATED','WEBHOOK_DISABLED','WEBHOOK_SECRET_ROTATED')),
    resource_type varchar(20) NOT NULL CHECK (resource_type IN ('ISSUER','CERTIFICATE','WEBHOOK')),
    resource_id uuid NOT NULL,
    correlation_id uuid NOT NULL
);
CREATE INDEX audit_events_scope_time ON billing.audit_events(tenant_id,occurred_at DESC,id DESC);
CREATE INDEX document_transitions_scope_time ON billing.document_transitions(tenant_id,occurred_at DESC,id DESC);
-- Do not copy XML, messages, cancellation reasons, or arbitrary configuration
-- into audit. Document transitions are the immutable source for status changes.
CREATE VIEW billing.audit_feed AS
SELECT id,tenant_id,occurred_at,actor,action,resource_type,resource_id,correlation_id,
    NULL::varchar(30) AS previous_status,NULL::varchar(30) AS new_status
FROM billing.audit_events
UNION ALL
SELECT id,tenant_id,occurred_at,actor,'DOCUMENT_TRANSITION'::varchar(40),'DOCUMENT'::varchar(20),
    document_id,correlation_id,previous_status,new_status
FROM billing.document_transitions;
GRANT SELECT,INSERT ON billing.audit_events TO billing_runtime;
GRANT SELECT ON billing.audit_feed TO billing_runtime;
