#!/usr/bin/env bash
# Run only against a disposable local PostgreSQL cluster as its administrator.
set -euo pipefail
: "${BILLING_MIGRATION_PASSWORD:?Set a disposable migration role password}"
: "${BILLING_RUNTIME_PASSWORD:?Set a disposable runtime role password}"
psql --set=ON_ERROR_STOP=1 --dbname=postgres <<'SQL'
\getenv migrator_password BILLING_MIGRATION_PASSWORD
\getenv runtime_password BILLING_RUNTIME_PASSWORD
SELECT 'CREATE ROLE billing_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE' WHERE NOT EXISTS
    (SELECT 1 FROM pg_roles WHERE rolname = 'billing_migrator') \gexec
SELECT 'CREATE ROLE billing_runtime LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE' WHERE NOT EXISTS
    (SELECT 1 FROM pg_roles WHERE rolname = 'billing_runtime') \gexec
ALTER ROLE billing_migrator PASSWORD :'migrator_password';
ALTER ROLE billing_runtime PASSWORD :'runtime_password';
SELECT 'CREATE DATABASE billing_local OWNER billing_migrator' WHERE NOT EXISTS
    (SELECT 1 FROM pg_database WHERE datname = 'billing_local') \gexec
REVOKE ALL ON DATABASE billing_local FROM PUBLIC;
GRANT CONNECT ON DATABASE billing_local TO billing_runtime;
\connect billing_local
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA IF NOT EXISTS billing AUTHORIZATION billing_migrator;
REVOKE ALL ON SCHEMA billing FROM PUBLIC;
GRANT USAGE ON SCHEMA billing TO billing_runtime;
SQL
