# Quarkus Billing System

A Java JVM application for electronic billing. The business API will use
`/api/v1`; Quarkus operational endpoints are under `/q`.

## Prerequisites

- JDK 25 (including `java`, `javac`, and `keytool`).
- A disposable PostgreSQL server and its `psql` client (or an existing local
  PostgreSQL instance).
- Network access to the Gradle distribution and Maven/Gradle repositories for the
  first build.

The checked-in, checksummed Gradle wrapper pins Gradle **9.2.1**. The Quarkus
Gradle plugin and platform BOM both pin **3.40.1.2**. No separately installed
Gradle or identity provider is required.

## Run locally

First prepare the [local database](#local-postgresql), then from the repository root:

```sh
java -version
./gradlew --version
./gradlew quarkusDev
```

The default local URL is <http://localhost:8080>. In another terminal:

```sh
curl -fsS http://localhost:8080/q/health/live
curl -fsS http://localhost:8080/q/openapi
```

Liveness returns HTTP 200 with `status: UP`. OpenAPI returns the service's
OpenAPI document. Stop dev mode with Ctrl+C.

## Build, test and run the JVM distribution

```sh
./gradlew clean build
java -jar build/quarkus-app/quarkus-run.jar
```

The fast-jar entry point is `build/quarkus-app/quarkus-run.jar`. Keep the **entire**
`build/quarkus-app/` distribution together (including its `app/`, `lib/` and
`quarkus/` directories); the runner JAR alone is not a self-contained artifact.
Use the same health and OpenAPI checks above against the packaged application.

Run `./gradlew test` for the JVM tests.

See [architecture and HTTP conventions](docs/architecture.md).

## Local PostgreSQL

Use an empty disposable local cluster, not a production instance. The setup
script requires administrator access to that cluster; do **not** run it against
shared infrastructure. Choose disposable passwords and export them (for
example, prompt without writing them into shell history):

```sh
export PGHOST=127.0.0.1 PGPORT=5432 PGUSER=postgres
read -rs -p 'Migration role password: ' BILLING_MIGRATION_PASSWORD; echo
read -rs -p 'Runtime role password: ' BILLING_RUNTIME_PASSWORD; echo
export BILLING_MIGRATION_PASSWORD BILLING_RUNTIME_PASSWORD
./scripts/setup-local-db.sh
export BILLING_MIGRATION_USERNAME=billing_migrator
export BILLING_RUNTIME_USERNAME=billing_runtime
export BILLING_JDBC_URL="jdbc:postgresql://${PGHOST}:${PGPORT}/billing_local"
export BILLING_REACTIVE_URL="postgresql://${PGHOST}:${PGPORT}/billing_local"
./gradlew test
```

Use the same environment for `./gradlew quarkusDev` and the packaged JVM.
Flyway runs at startup against schema `billing` using the migration role;
Hibernate never creates or alters schema objects. With a new database the first
start creates Flyway history and `billing.tenants`; a second start validates
history and applies zero pending migrations. The runtime role owns no schema
objects and has only explicit per-table DML grants. The JDBC URL and
migration credentials are for Flyway, not business persistence. Business
repositories use reactive PostgreSQL and Panache.

Check migration history and seed one fixed synthetic tenant (using the
migration/owner role):

```sh
PGUSER="$BILLING_MIGRATION_USERNAME" PGPASSWORD="$BILLING_MIGRATION_PASSWORD" \
  psql -d billing_local -c 'SELECT version, success FROM billing.flyway_schema_history;'
PGUSER="$BILLING_MIGRATION_USERNAME" PGPASSWORD="$BILLING_MIGRATION_PASSWORD" \
  psql -d billing_local -f scripts/seed-local-tenant.sql
PGUSER="$BILLING_RUNTIME_USERNAME" PGPASSWORD="$BILLING_RUNTIME_PASSWORD" \
  psql -d billing_local -c 'SELECT id, display_name, active FROM billing.tenants;'
```

In a separately administered environment, provision the same restricted
`billing_runtime` role (or grant membership to the configured runtime login)
and a migration role that owns `billing`; keep credentials in deployment
configuration, never source control. Disable automatic Dev Services as the
tests exercise the real configured PostgreSQL instance. To reset the local
fixtures, stop the application and recreate the disposable database/cluster;
there is no automatic Flyway clean.
