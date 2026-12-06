-- Synthetic tenant for a disposable local environment. Rerunnable.
INSERT INTO billing.tenants (id, display_name, active)
VALUES ('00000000-0000-4000-8000-000000000001', 'Local test tenant', true)
ON CONFLICT (id) DO NOTHING;
