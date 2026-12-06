# Document events and webhook delivery

A public document transition and its event share a PostgreSQL transaction.
V15 gives every transition a durable envelope, even if no subscription matches.
The event ID is the immutable transition UUID. The payload is UTF-8 JSON with
only `schemaVersion`, `eventId`, `type`, `occurredAt`, `documentId`,
`issuerId`, `documentType` and `status`. It contains no XML, buyer,
credentials or receiver details. Public state names map to the seven
`document.*` event names in OpenAPI. The per-tenant event head serializes
new appends through commit; the historical prefix is backfilled deterministically
from pre-V15 transitions (true historical commit order was not recorded).
There is no event deletion policy in this version. The optional
[tenant SSE endpoint](event-stream.md) reuses these exact durable events
independently of webhook subscriptions.

## Administration and destinations

All routes under `/api/v1/webhooks` require a tenant's billing-admin token.
POST accepts name, approved HTTPS URL, nonempty eventTypes and optional
tenant-owned issuerId. The 201 response has `{id,secret}` and a Location.
PATCH accepts eventTypes, issuerId (null clears the filter) and enabled.
DELETE disables rather than deleting; GET/list retain safe metadata.
POST `/{id}/rotate-secret` returns `{id,secret}` once, with no-store.
Store the returned secret in the receiving application's secret facility.
GET `/{id}/deliveries?limit=20&cursor=...` returns a UUID-keyset page with
job status, attempts, failures, timestamps and last HTTP code.
No read operation returns signing material or remote bodies.

Configure exact operator-approved HTTPS URLs using
`BILLING_WEBHOOK_ALLOWED_URLS` (comma-separated). Empty means no production
destinations. Userinfo, queries, fragments, non-normalized paths, wildcard
matching and redirects are not allowed. The operator owns the allowlist
and must use trusted receiver DNS and network egress controls. The test
profile permits only numeric IPv4 loopback HTTP destinations. It is not
a production callback policy. `BILLING_WEBHOOK_CONNECT_TIMEOUT` (PT5S) and
`BILLING_WEBHOOK_REQUEST_TIMEOUT` (PT20S) are bounded to 30 seconds.
Both registration and outbound delivery enforce the policy.

Signing secrets are randomly generated 32-byte base64url strings. The
existing `BILLING_CERTIFICATE_KEY` deployment encryption facility uses
AES-256-GCM to wrap them with a distinct tenant/subscription/version context
and independent nonce; the PKCS#12 encryption context remains unchanged.
Rotation replaces the encrypted secret, never the event bytes.

## Receiver contract

The POST body is the exact persisted JSON bytes, with
`Content-Type: application/json`, `X-Webhook-Event` (type),
`X-Webhook-Id` (event UUID), `X-Webhook-Attempt` (claim number starting at
1), and `X-Webhook-Signature` (lowercase hex HMAC-SHA256 of the raw bytes,
keyed by the UTF-8 secret as issued). Verify the signature against the
unmodified received bytes with a constant-time comparison, then parse the
JSON and deduplicate by event ID. During rotation a receiver may need a short
overlap between old and new secrets for an already in-flight request.

Each matching active subscription/event pair has one durable delivery
and shared worker job. Rollback removes both. Before an attempt the worker
reads the current enabled flag and encrypted secret. A disabled subscription
is skipped without POST; an in-flight request cannot be recalled. Success
is any 2xx. Transport failures, 408, 429 and 5xx retry with the shared
bounded policy; other HTTP codes fail permanently. No redirect is followed,
and only the response status is saved. Attempts have start/finish time,
outcome and optional HTTP code. Reclaim abandons an in-flight attempt,
and a recorded success is reused if a worker died before completing its job.
The transport is at least once: a response lost after the receiver has
committed can cause a duplicate. Delivery outcomes never modify fiscal state.

## Local verification

```sh
./gradlew test --tests '*WebhookWorkflowTest'
./gradlew clean build
```

The local stub captures the body and signed headers, returns 503 then 204,
and tests changing the secret between attempts and reconstructing the worker.
Tests also cover publication without matches, rollback, duplicate scheduling,
disabled and foreign subscriptions, roles, invalid event names, disallowed
destinations, terminal 400/302 (no redirect), bounded retries and redaction.
No external receiver is contacted.
