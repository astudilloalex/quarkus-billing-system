# Audit and operations

V16 records a UUID correlation on each durable job and immutable document
transition. The admin audit feed combines the existing transition history
with append-only committed issuer, certificate and webhook change records.
The latter are written in the business transaction; an unchanged PATCH or
already-disabled record is not another change. Certificate replacement
records the old activation ending and the new activation beginning. Historical
transitions remain visible; prior correlation IDs are generated during
migration because they were not previously recorded. Pre-V16 configuration
changes cannot be reconstructed accurately.

## Administrator audit API

`GET /api/v1/audit-events` requires billing-admin. The SQL predicate always
includes the authenticated tenant. Optional exact filters: `action`,
`resourceType` (DOCUMENT, ISSUER, CERTIFICATE, WEBHOOK), `resourceId`,
`from` and `to` (UTC ISO-8601 with Z), `limit` 1–100 and opaque `cursor`.
Results are sorted by timestamp and UUID descending; `nextCursor` is null
on the last page. The documented actions are DOCUMENT_TRANSITION,
ISSUER_CREATED, ISSUER_UPDATED, CERTIFICATE_ACTIVATED,
CERTIFICATE_DEACTIVATED, WEBHOOK_CREATED, WEBHOOK_UPDATED, WEBHOOK_DISABLED
and WEBHOOK_SECRET_ROTATED.

Each record exposes event ID, occurrence time, verified actor or explicit
worker identity, action, resource type/ID, correlation ID and previous/new
public document status where applicable. Internal tenant ownership is stored
but not taken from client input. The API never includes fiscal messages,
XML/PDF, P12, password, webhook secret/URL, bearer token, buyer data or
arbitrary payloads. There is no audit mutation endpoint.

Use `X-Correlation-Id` with a UUID on an inbound command. The server uses
that opaque ID or generates a new UUID and returns it on the response.
The job retains it across leases and passes it into claim hooks, document
transitions, spawned jobs and structured worker/SOAP logs. The
`billing.operations` log category emits the stable keys `event`,
`correlation_id`, `job_id`, `job_kind`, `operation`, `outcome`,
`attempt` and `duration_ms` as applicable. No fiscal payload or network
address is logged by those records.

## Probes and metrics

The business listener remains port 8080. The Quarkus management interface
defaults to `127.0.0.1:9000`; configure `BILLING_MANAGEMENT_HOST` and
`BILLING_MANAGEMENT_PORT` only for a trusted management network (for an
isolated container, publish the port on host loopback only). The public
business listener does not serve health/metrics. OpenAPI remains at
`/q/openapi` on the business listener.

* `/q/health/live`: process only.
* `/q/health/ready`: a bounded SELECT 1 through the actual reactive runtime
  PostgreSQL pool, not the migration credentials or SRI. Unavailable
  connection => DOWN (503); the process may still be live.
* `/q/metrics`: Prometheus text. Quarkus SmallRye Health and Micrometer
  Prometheus are managed by the pinned 3.40.1.2 BOM.

| Exported series | Bounded labels | Unit and interpretation |
| --- | --- | --- |
| `billing_sri_outcomes_total` | operation (reception/authorization), outcome (fixed reply/failure enum) | Counter, one per completed SOAP attempt |
| `billing_sri_duration_seconds_count`, `_sum`, `_max` | operation, outcome | Timer count and elapsed seconds |
| `billing_job_attempts_total` | job_kind, outcome (completed, deferred, retryable_failure, terminal_failure, lost, skipped, infrastructure_failure) | Counter, one classified claim disposition |
| `billing_jobs_waiting` | job_kind | Gauge, durable QUEUED row count including future due work |
| `billing_queue_sample_available` | none | 1 if last sample succeeded, 0 if it failed/not yet sampled |

The queue sampler queries PostgreSQL every five seconds and caps its wait
at two seconds. Failed samples retain the last count but clear availability.
The billing tags never contain access keys, tenant/job/document IDs, request
URLs or exception text. A transport timeout increments the outcome counter
even if reception may have happened; it does not create a new reception.

## Runbook

1. If waiting work accumulates, check readiness and
   `billing_queue_sample_available`. When DOWN/0, restore the runtime
   database connection and check migration/runtime role separation.
2. With the database healthy, inspect `billing_jobs_waiting` by kind and
   `billing_job_attempts_total` outcomes. For repeated lookup deferrals,
   inspect the configured polling budget and the SRI outcome/timer series.
3. For SRI timeouts, inspect `billing_sri_outcomes_total` with
   `outcome="read_timeout"` and operation. Correlate the structured
   JOB_ATTEMPT, SRI_OUTCOME and JOB_OUTCOME by correlation/job UUID.
   Use authorization reconciliation for uncertain work. If the document reaches
   review without registration evidence, use the [controlled recovery command](issuance-recovery.md#controlled-resubmission).
4. For terminal issuance failure, inspect the document status, local review
   reason and the scoped issuance job's last failure/state. Before the
   reception marker it should be REVIEW_REQUIRED; after it, authorization
   lookup should be outstanding or the document already decided/reviewed.
   For a historical PROCESSING orphan, verify no outstanding job remains.
   Correct the local cause and use `POST /api/v1/documents/{id}/retry-issuance`
   only for a proven unmarked failed issuance; use `/reconcile` for possible
   reception. Never reset the marker, edit persisted fiscal bytes or change
   terminal job rows to reactivate them. See [issuance recovery](issuance-recovery.md).
5. For local RIDE failures, inspect its own job status/attempts; never
   repeat reception or lookup just to rebuild a PDF. Webhook attempts have
   their own delivery page and do not change the fiscal state.

## Local verification

```sh
./gradlew test --tests '*AuditWorkflowTest' \
  --tests '*IssuanceWorkflowTest.timeoutMetricsAndWorkerLogsKeepInboundCorrelationWithoutFiscalPayload' \
  --tests '*BootstrapTest'
./gradlew clean build
```

These tests use the local OIDC issuer, PostgreSQL, synthetic certificate
and a loopback SOAP responder. They prove immutable audit/replay/rollback
and scoped filtering, actual timed-out reception, correlated logs, metrics
and management boundary with live readiness during SRI outage. XML
preparation in the SOAP test has the same explicit test-only boundary as
the earlier fiscal fixtures pending original official schemas. The packaged
local deployment runbook separately checks database outage/recovery.
