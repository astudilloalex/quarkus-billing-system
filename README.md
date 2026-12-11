# Quarkus Billing System

A Java JVM application for electronic billing. The business API uses
`/api/v1`; Quarkus operational endpoints are under `/q`.

## Start here

This repository is the English Quarkus migration of the
[pinned upstream revision](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/tree/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac).
See [migration parity](docs/migration-coverage.md),
[architecture](docs/architecture.md), [deployment](docs/local-deployment.md),
and the [operator runbook](docs/operations.md).

**Fiscal evidence:** the original five baseline SRI XSDs and optional type-03 XSD, original archive
members and current guide 2.34 PDF hash are pinned in [the XML contract](docs/sri-xml-contracts.md).
Local full unsigned/signed schema validation, independent signatures and
synthetic SOAP/PDF tests establish the documented offline contract, not
live regulatory authorization or additional unsupported tax profiles.
Missing or altered schema assets fail closed. Never send fixture documents
to a live SRI endpoint.

## Prerequisites

- Java **25** (Temurin 25.0.5.1+2 used for the local evidence, including
  java/javac/keytool), PostgreSQL **19.0** for the disposable database,
  curl, OpenSSL and Python 3.
- Rootless Podman 5.x for the local container recipe. A JVM-only setup
  with psql is also supported. For the full downloadable PDF walkthrough,
  use a local pdftotext reader; automated PDF assertions use PDFBox.
- Network access to the Gradle distribution and Maven/Gradle repositories
  for the first build, or an already populated local Gradle cache.

The committed checksummed Gradle wrapper pins **9.2.1**, and the Quarkus
plugin and platform BOM both pin **3.40.1.2**. No separate Gradle, Redis
broker, hosted renderer or hosted telemetry stack is needed.

## Local container quick start

Only use synthetic data. The recipe starts PostgreSQL with a persistent
named volume, a disposable signed OIDC issuer and SOAP simulator, and the
Java 25 fast-jar application. It generates disposable environment files
with restrictive permissions; secrets never belong in git.

```sh
./scripts/local/containers.sh build
# Explicitly enable only the mock mailbox for the full disposable optional checks.
BILLING_LOCAL_ENABLE_MOCK_EMAIL=true ./scripts/local/containers.sh up
./scripts/local/containers.sh status
TOKEN=$(./scripts/local/containers.sh token billing-admin)
curl -fsS -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/issuers
curl -fsS http://127.0.0.1:9000/q/health/live
curl -fsS http://127.0.0.1:9000/q/health/ready
curl -fsS http://127.0.0.1:8080/q/openapi
```

Business HTTP is **8080**. Health and metrics are **9000** on the separate
management interface. The disposable fixture interface is **8181**; all
published ports bind host loopback. The recipe selects the test profile
explicitly and enables scheduled workers. Restart the app with
`./scripts/local/containers.sh restart`. `down` removes containers, not
the database volume. To intentionally destroy only the disposable stack,
use `reset --confirm-disposable` (see the deployment guide).

The repeatable [integration walkthrough](docs/integration-guide.md) provisions
a synthetic issuer/location/certificate and runs the English request examples:

```sh
./scripts/local/walkthrough.sh --full
```

The full walkthrough uses the pinned original contracts and verifies all six
synthetic local authorizations and PDFs, idempotent replay, one explicit
rejection, tenant isolation, one mock-only email and ordered SSE replay across
the app restart. The mock-email setting must be explicit when creating the
disposable stack; if omitted, local email is disabled. For an existing
disposable stack, follow the [integration guide](docs/integration-guide.md).
The historical `--gate-only` diagnostic is for an installation with missing
official pins, not the normal package.

## Build, test and run the JVM distribution

With the disposable database, OIDC and encryption configuration below:

```sh
java -version
./gradlew --version
./gradlew clean build
java -jar build/quarkus-app/quarkus-run.jar
```

The fast-jar entry point is `build/quarkus-app/quarkus-run.jar`. Keep the
**entire** distribution together (including app/, lib/ and quarkus/);
the runner JAR alone is not a self-contained artifact. Dev mode is
`./gradlew quarkusDev`. Use the same business and management checks above.
Set `QUARKUS_HTTP_TEST_PORT` and `QUARKUS_MANAGEMENT_TEST_PORT` to unused
ports if the default test listeners (8081/9001) are occupied.

See [architecture and HTTP conventions](docs/architecture.md), the Flyway
migrations under `src/main/resources/db/migration`, and the individual
[fiscal mapping contracts](docs/integration-guide.md#document-types).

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

## Authentication and tenant provisioning

Business requests require an OIDC access token in the
`Authorization: Bearer <token>` header. Set
`BILLING_OIDC_ISSUER` to the trusted provider's exact issuer URL and
`BILLING_OIDC_AUDIENCE` to the API's accepted audience. Quarkus verifies the
signature against discovery/JWKS, issuer, audience, and expiration. Configure
the identity provider to include a string UUID `tenant_id`, a nonempty
`sub` and the following roles in `realm_access.roles`:

| Role | Read | Billing commands | Configuration |
| --- | --- | --- | --- |
| billing-reader | yes | no | no |
| billing-writer | yes | yes | no |
| billing-admin | yes | yes | yes |

Provision an active `billing.tenants` row with the same UUID (see the seed
script above); a signed identity without an active tenant or with insufficient
role returns 403. Invalid, missing or expired tokens return 401 with the Bearer
challenge. All tenant-owned resource queries must use the verified tenant UUID
and resource UUID (or the verified owner chain); foreign and nonexistent IDs
are indistinguishable (404). Header, body, and query tenant values do not
change the authenticated tenant. Users, passwords and service accounts are
administered at the identity provider; no local login or superadmin API.

Each incoming business operation must resolve `OidcCaller.require(READ |
COMMAND | CONFIGURE)` before passing a `CallerContext` to its use case. This
resolves the active tenant through the nonblocking registry; the signed
claim, never the request, scopes repositories. Management endpoints under
`/q` have separate security configuration.

For disposable native-JVM development, start the standalone fixture in
another terminal. Its signing keys are ephemeral and the source is not
packaged in the business application:

```sh
java scripts/local/FixtureServer.java --disposable-only
```

Configure the application and obtain a short-lived synthetic token:

```sh
export BILLING_OIDC_ISSUER=http://127.0.0.1:8181
export BILLING_OIDC_AUDIENCE=billing-local-api
export BILLING_SRI_RECEPTION_TEST_URL=http://127.0.0.1:8181/receive
export BILLING_SRI_AUTHORIZATION_TEST_URL=http://127.0.0.1:8181/lookup
export BILLING_SRI_RECEPTION_PRODUCTION_URL=http://127.0.0.1:8181/receive
export BILLING_SRI_AUTHORIZATION_PRODUCTION_URL=http://127.0.0.1:8181/lookup
export QUARKUS_PROFILE=test QUARKUS_SCHEDULER_ENABLED=true
export BILLING_CERTIFICATE_KEY=$(openssl rand -base64 32)
TOKEN=$(curl -fsS 'http://127.0.0.1:8181/fixture/token?tenant=00000000-0000-4000-8000-000000000001&role=billing-admin' | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
java -jar build/quarkus-app/quarkus-run.jar
```

Keep the same encryption key across restarts of the same disposable DB.
Both SRI environment URLs point to the simulator, which rejects non-TEST
receipts; there is no live submission. The fixture is not an identity
provider for real tenants. The Gradle tests start their own signed OIDC
fixture, generate disposable certificates, and verify actual OIDC signature,
issuer, audience, expiry and tenant/role behavior against real PostgreSQL.

## Issuer configuration

With the local identity fixture and the seeded active tenant, obtain a
`billing-admin` token (use `role=billing-admin` in the fixture request).
Register a synthetic issuer:

```sh
curl -i -X POST http://localhost:8080/api/v1/issuers \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"taxId":"0190000000001","legalName":"Demo Issuer","headOfficeAddress":"Cuenca","environment":"TEST"}'
```

The response is 201 with the registered issuer and a `Location` header.
All billing roles can GET that URL and list `/api/v1/issuers`. The list
defaults to 20 active records, ordered by UUID; pass the returned
`nextCursor` as `cursor` to continue, or `status=INACTIVE` for inactive
records. A PATCH by an administrator updates only supplied mutable members;
optional nullable strings may be cleared with JSON null. Setting
`status: INACTIVE` keeps historical lookup available. Ownership and tax ID
are immutable, and tenant override fields are rejected. See `/q/openapi`
for request schemas and the mapping from the pinned Spanish field names.

## Establishments and emission points

Create an establishment under the issuer with
`POST /api/v1/issuers/{issuerId}/establishments` and
`{"code":"001","address":"Cuenca"}`. Use its returned ID to register a point
at `POST /api/v1/establishments/{establishmentId}/emission-points` with
`{"code":"002","description":"Main counter"}`. Both return 201 and a
retrievable Location. Administrators can PATCH address/description and
status; all roles can read. Each collection uses the issuer's UUID keyset
pagination convention. Codes and parent links cannot change.

A point is eligible for issuance only when the issuer, establishment and
point are all active. Inactive ancestors prevent new child creation, but
existing records remain readable and preserve their own status when an
ancestor is reactivated. Creating or editing locations does not consume
fiscal numbers. The pinned upstream creation service creates an establishment
implicitly and initializes sequences; the migration deliberately makes those
operations explicit and leaves numbering to the sequence story.

## Dated catalogs

All authenticated billing roles can read
`GET /api/v1/catalogs/{catalog}?effectiveOn=YYYY-MM-DD` (default: current date
in Ecuador's mainland time zone, America/Guayaquil). The catalog names
are tax-rates, withholding-codes, payment-methods, identification-types,
supporting-document-types, transfer-reasons, foreign-payment-countries and isd-import-subheadings. Responses use
`{items,nextCursor}`, with UUID cursor and limit 1–100 (default 20), sorted
by parent code then code. Codes are strings. Entries include source identity,
classification and known date bounds. Application-specific transfer reasons
are marked and not accepted as official fiscal codes.

The [seed manifest](docs/catalog-seed-manifest.md) records verified,
corrected and deferred upstream values, including the general 15% VAT period in 2026. Do not treat this initial catalog as a tax determination;
when a fiscal rule has not been verified, the shared resolver rejects it
rather than using an unsupported rate. Shared catalogs are read-only to all
tenant roles and change only through reviewed migrations.

## Issuer signing credentials

Set `BILLING_CERTIFICATE_KEY` to an externally managed, Base64-encoded
32-byte AES key. For an isolated disposable database only, generate one with
`openssl rand -base64 32` and export it without committing its value. Keep
the same key for the lifetime of that database and back it up independently
in a secret manager; restoring the database without the key cannot restore
signing capability. Do not rotate the encryption key by simply replacing the
setting: re-encryption requires a separate controlled migration.

Generate a disposable signing fixture with JDK `keytool` (choose a disposable
password, use a temporary directory, and do not commit the file):

```sh
keytool -genkeypair -alias billing-local -keyalg RSA -keysize 2048 \
  -dname 'CN=Synthetic billing signer' -validity 365 -storetype PKCS12 \
  -keystore /tmp/billing-local.p12
read -rs -p 'Fixture certificate password: ' CERTIFICATE_PASSWORD; echo
curl -i -X POST "http://localhost:8080/api/v1/issuers/$ISSUER_ID/certificates" \
  -H "Authorization: Bearer $TOKEN" \
  -F 'file=@/tmp/billing-local.p12' -F "password=$CERTIFICATE_PASSWORD"
```

Administrators can GET collection/version metadata and DELETE a version to
deactivate it. Uploads atomically replace the active version; previous
metadata and encrypted bytes remain. An inactive version is never selected
automatically. The exact original PKCS#12 bytes and password are stored only
inside a version-bound AES-256-GCM envelope using a unique 96-bit nonce and
a 128-bit tag. Key matching and validity are checked by the JDK off the
event loop; signing-time lookup repeats validity checks. Only metadata is
returned over HTTP. The default file size limit is 1 MiB
(`BILLING_CERTIFICATE_MAX_BYTES`); the complete HTTP body limit defaults to
2 MiB (`BILLING_MAX_HTTP_BODY_SIZE`) to accommodate multipart framing. Set
the latter above the file limit. Quarkus deletes temporary uploads at request
end; do not log or retain passwords or private signing material.

## Fiscal sequences and access keys

Before cutover, stop any other writer to the physical series and obtain its
last externally issued number. An administrator can initialize/advance a
counter with `PUT /api/v1/emission-points/{id}/sequences/INVOICE?environment=TEST`
and `{"lastUsed":125}`. The next accepted document will reserve 000000126.
GET on the same URL reads the last committed number; it does not reserve one.
An equal cutover is idempotent; decreases and allocation after 999999999 are
conflicts. TEST and PRODUCTION have distinct series. A physical series can
belong to only one tenant-owned counter even when another tenant has a
matching RUC/profile; the second tenant receives a generic conflict.

Allocation reserves a new row with PostgreSQL `ON CONFLICT DO NOTHING` so both
logical and physical unique indexes arbitrate concurrent first inserts. On
conflict, a separate statement under READ COMMITTED atomically advances only
the exact owning series. Targeting just one of the two unique indexes for
an upsert can race with the other index on first allocation. Both statements
share the calling reactive transaction; the internal allocator never commits
independently. A rollback releases the uncommitted reservation; committed
numbers are never reused. The 49-digit
SRI access key uses the issue date, type, issuer, environment, locations,
sequence, saved eight-digit numeric code, normal issuance code 1, and
Modulo 11. The saved numeric code and number will be persisted alongside
document acceptance in the issuance transaction.

## Document identity and lifecycle

The immutable accepted document stores its tenant, issuer/location IDs, type,
environment, date-only issue date, nine-digit sequence, access key, numeric
code, schema version and fiscal snapshot. Later issuer configuration changes
do not change accepted XML inputs. No signing password or private key is
stored in that snapshot. Snapshot and message JSON use JSON-validated PostgreSQL
text columns to preserve exact decimal tokens and avoid transport JSON coercion;
identity, state and event instants are separate typed columns.

| Type | SRI code |
| --- | --- |
| INVOICE | 01 |
| PURCHASE_SETTLEMENT (optional #32) | 03 |
| CREDIT_NOTE | 04 |
| DEBIT_NOTE | 05 |
| DISPATCH_GUIDE | 06 |
| WITHHOLDING_CERTIFICATE | 07 |

| Public state | Meaning |
| --- | --- |
| QUEUED | Accepted or explicitly retried; waiting to be claimed |
| PROCESSING | Claimed for processing, backing off or awaiting lookup of an uncertain reception |
| RECEIVED | Positive SRI reception (RECIBIDA) |
| AUTHORIZED | Matching definitive AUTORIZADO evidence; number and date present |
| REJECTED | Explicit definitive refusal (such as NO AUTORIZADO), not transport failure |
| REVIEW_REQUIRED | Exhausted or uncertain outcome; safe local retry before reception, reconciliation after a possible reception |
| CANCELLED | Local cancellation before claiming, not SRI annulment |

A state transition and its evidence event are persisted together with version,
actor/source and UTC instant. Acceptance starts at version zero with an event.
Duplicate notifications and late results do not create a new transition or
downgrade a terminal document. An empty reply, timeout or ordinary retry is
not a fiscal refusal. Competing actual writes must match the current version
and state. The issuance, network and query operations below share these persisted facts.

## Fiscal identification and exact amounts

Use the dated catalog resolver before calculation. IDs and fiscal codes remain
strings. The SRI [electronic billing page](https://www.sri.gob.ec/facturacion-electronica)
explicitly states that company/public entity and certain foreign-person RUCs
need not follow a specific checksum algorithm. For the baseline, RUC is
13 ASCII digits, national ID 10 digits; no undocumented checksum rejection.
Table 6 and Annexes 1, 3 and 10 of technical sheet 2.34 specify the typed
identification codes and up-to-20-character receipt/withholding fields.
Table 15 gives the dispatch recipient 10–20 and carrier 10–13 limits.
The supported passport/foreign format is alphanumeric, not a numeric
checksum. Final consumer 07 is allowed only for the invoice buyer with
9999999999999 and a payable value no greater than USD 50 (section 9.10).

The JSON adapter reads decimal tokens directly as BigDecimal; numeric
strings and binary floating-point intermediates are not accepted. Quantity
and unit price retain up to six decimals, money inputs up to two (technical
sheet 2.34 §9.17). Multiply quantity by unit price exactly, reject discount
over gross, subtract discount, then round the line net to two decimals using
HALF_UP (1 × 1.005000 becomes 1.01). For VAT-only lines, the rounded net is
the tax base; multiply by the documented percentage, divide by 100 and round
each tax amount HALF_UP to two decimals. Group by family and rate code and
sum rounded line amounts, never round a second time from aggregated raw
tax. Supplied rate/base/amount and payment totals must match the recomputation.
Credit adjustments, debit reason totals and withheld amounts use separate
types; dispatch guides have no monetary total. Tax-on-tax, specific or
variable rules require explicit later fiscal mapping instead of a guessed
calculation. XSD-specific width and signature-stage validation belong to
the XML story. The 15% arithmetic tests use fixture rates, not a claim of a
current general rate.

## Fiscal artifacts

The artifact port stores immutable binary payloads in PostgreSQL rather than
reference-style filesystem paths (pinned `xml-storage.service.ts`, method
`saveAllXmls`). Each tenant/document/kind is unique; the scoped foreign key
prevents cross-tenant attachment. The runtime role cannot update or delete
artifacts. Store-once returns the original metadata for exactly identical
bytes; a different payload produces `ARTIFACT_INTEGRITY_CONFLICT` without
changing it. Database checks validate SHA-256, length and media type.
Metadata projections never select the content column. A write joins an
existing reactive transaction, or starts a transaction for a standalone
write. A missing artifact is distinct from present zero-length content.

The four kinds are unsigned XML, exact signed XML, the returned authorization
element (not the SOAP envelope or a reconstructed document), and RIDE PDF.
The storage port never interprets or regenerates bytes or opens a client
path. Document workflows produce/validate the correct payload at each stage.

Run `./gradlew test --tests '*DocumentRepositoryTest' --console=plain` with
the local PostgreSQL setup above for bytes, digest, metadata, concurrent
idempotence, cross-tenant isolation, conflict and transaction rollback proof.

## Durable jobs

V9 introduces a PostgreSQL queue instead of reference BullMQ/Redis
(`src/common/queues/queue.module.ts` and `sri-emision.processor.ts` at the
pinned commit). Jobs contain only scoped document references and bounded
categories, never fiscal XML or credentials. Enqueue must join the acceptance
transaction. An outstanding tenant/kind/business key coalesces, while a
terminal job does not prohibit a later lookup for the same key.

A scheduler tick claims only kinds with registered handlers, at most one
configured batch, using PostgreSQL `FOR UPDATE SKIP LOCKED`. The lease commits
before the reactive handler runs; the scheduler skips overlapping ticks
within a replica, and row locking separates replicas. Starting work requires
the tenant, job ID, token and an unexpired lease. Completion, deferral and
failure are token-fenced updates; expiry alone does not discard an already
finished result. If finalization wins before a reclaim, the job is settled.
If reclaim wins, its new token prevents the previous worker's update. The
scheduler reports both skipped claims and lost finalizations explicitly.
Expired claims can be reclaimed with a new token. Claim count includes
recovery and polls; technical failure count alone consumes retry budget.
Deferred polls do not count as failures. Technical failure retries use
exponential backoff capped at the configured maximum; exhaustion is distinct
from explicit non-retryable failure and completion.

| Variable | Default |
| --- | --- |
| BILLING_JOB_TICK_INTERVAL | 1s |
| BILLING_JOB_BATCH_SIZE | 10 |
| BILLING_JOB_LEASE_DURATION | PT60S |
| BILLING_JOB_MAX_FAILURES | 5 |
| BILLING_JOB_INITIAL_BACKOFF | PT5S |
| BILLING_JOB_MAX_BACKOFF | PT5M |

The issuance, authorization lookup, RIDE and webhook handlers use the shared queue. The issuance
claim transitions eligible documents in the same short transaction and uses
a claim-token check before authorizing transmission. A handler may not promise
exactly-once external effects merely from a lease; the durable reception
marker and review/reconciliation decisions are workflow responsibilities.
Terminal technical issuance failure and its document decision share one
transaction: before the reception marker the document requires review;
after the marker the original key is handed to authorization lookup
without resending. A completed review cycle is not automatically reopened.

Run `./gradlew test --tests '*DocumentRepositoryTest' --console=plain` for
actual concurrent claims, deterministic expiry/recovery and stale tokens,
retry and exhaustion, enqueue rollback/coalescence, a fake worker that
verifies the committed lease from an independent database session, a
61-second successful execution on a 60-second lease, and a competing worker
that reclaims and finalizes before the old worker returns.


## Billing workflows

Every initial issuance route requires a writer/admin bearer token and an
`Idempotency-Key`. The body is an English typed business request, not XML,
an issuer RUC override, a tenant override or an official access key.
OpenAPI at `/q/openapi` is the HTTP contract.

| POST route | SRI root / selected target version | Complete synthetic request |
| --- | --- | --- |
| /api/v1/invoices | factura 1.1.0 | [invoice-mixed.json](docs/fixtures/invoice-mixed.json) |
| /api/v1/credit-notes | notaCredito 1.1.0 | [credit-note-zero.json](docs/fixtures/credit-note-zero.json) |
| /api/v1/debit-notes | notaDebito 1.0.0 | [debit-note-zero.json](docs/fixtures/debit-note-zero.json) |
| /api/v1/withholding-certificates | comprobanteRetencion 2.0.0 ATS | [withholding-domestic.json](docs/fixtures/withholding-domestic.json) |
| /api/v1/dispatch-guides | guiaRemision 1.1.0 | [dispatch-guide.json](docs/fixtures/dispatch-guide.json) |

Issue acceptance is normally 202 and includes a Location pointing to the
tenant-owned document. Equivalent replay returns the same document/key,
with no new number/job; changed input for the same key returns 409.
`Prefer: wait=5` optionally waits at most five seconds for a final result
without holding a database transaction. See
[issuance recovery](docs/issuance-recovery.md) and
[authorization reconciliation](docs/authorization-reconciliation.md).

GET `/api/v1/documents` searches/filter-pages with an opaque cursor.
GET `/api/v1/documents/{id}` reads details, original SRI messages and local
review reason. The tenant-scoped artifact routes provide exact signed XML,
authorization wrapper and RIDE (404 until available). Reads never send SOAP.
POST `/{id}/cancel` under the documents collection is local cancellation
only before the first-ever claim. POST `/{id}/retry-issuance` starts a new
job on the same document after unmarked local/technical issuance failure;
concurrent requests for outstanding retry work coalesce. POST
`/{id}/reconcile` schedules authorization lookup. A writer can use
`/{id}/resubmit` with an Idempotency-Key to [recover an uncertain reception](docs/issuance-recovery.md#controlled-resubmission). See
[issuance recovery](docs/issuance-recovery.md), [queries](docs/document-queries.md),
[cancellation](docs/local-cancellation.md), and [RIDE](docs/ride-rendering.md).

HTTP 400/401/403/404/409/413/422/503 errors use problem details. A successful
HTTP document read can report REJECTED or REVIEW_REQUIRED; those are fiscal
workflow states with original SRI evidence/local diagnostic categories,
not an HTTP transport status.

[Webhooks](docs/webhooks.md) deliver signed durable events to approved
receivers. [Operations](docs/operations.md) documents admin audit, correlation,
health and metric series. The three optional extensions are tracked
individually: #32 purchase settlements (type 03), #33 explicit email delivery,
and #34 tenant SSE. The [type 03 extension](docs/purchase-settlements.md)
adds POST /api/v1/purchase-settlements, with its own byte-pinned type-03 source
mapping and verified supplier fixture. [Explicit email
delivery](docs/email-delivery.md) queues the exact retained XML/PDF to
the recorded single recipient, with scoped receipts, persistent retry
and review of ambiguous SMTP outcomes. It is disabled by default. [Tenant SSE](docs/event-stream.md)
streams the durable status events, supports a scoped Last-Event-ID cursor
and disconnect/expiry cleanup. These extensions
are not inferred to be part of the five-route core contract. See the [parity matrix](docs/migration-coverage.md).
