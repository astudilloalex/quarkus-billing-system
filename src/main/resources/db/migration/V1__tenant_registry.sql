CREATE TABLE billing.tenants (
    id uuid PRIMARY KEY,
    display_name text NOT NULL CHECK (length(btrim(display_name)) > 0),
    active boolean NOT NULL DEFAULT true
);

-- Explicit per-table grants; no ownership or DDL privileges for the runtime role.
GRANT SELECT, INSERT, UPDATE, DELETE ON billing.tenants TO billing_runtime;
