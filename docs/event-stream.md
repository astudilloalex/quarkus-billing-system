# Optional tenant document event stream (#34)

The optional SSE route uses the exact durable event recorded for document
transitions in [#28](webhooks.md), whether or not a webhook is configured.
It is a tenant status feed, not a general template, certificate, or
infrastructure broadcast.

## HTTP and cursor contract

```sh
BASE=http://127.0.0.1:8080/api/v1
curl --no-buffer -H "Authorization: Bearer $TOKEN" \
  -H 'Accept: text/event-stream' "$BASE/events"

# Reconnect with the last fully consumed event UUID (not its timestamp):
curl --no-buffer -H "Authorization: Bearer $TOKEN" \
  -H 'Accept: text/event-stream' \
  -H "Last-Event-ID: $LAST_EVENT_ID" "$BASE/events"
```

All three billing roles may subscribe only to their verified tenant. A
header bearer token is required; there is no query-token variant. Browser
clients should use streaming fetch with an Authorization header rather than
native EventSource with an authentication token in the URL. Authorization,
tenant status and cursor resolution finish before the HTTP stream begins,
so denial is an ordinary problem response (401/403). A missing/expired/
foreign/unparseable supplied cursor returns the same 409
`EVENT_CURSOR_UNAVAILABLE` problem. Refresh the document list, then reconnect
without a cursor. A request without a Last-Event-ID (or with the empty reset
cursor) captures the tenant's committed head, then sees only subsequent
committed changes. A valid cursor resumes **strictly after** that event.

A representative event has this framing (UUIDs synthetic):

```text
id: 00000000-0000-4000-8000-000000000010
event: document.authorized
data: {"schemaVersion":1,"eventId":"00000000-0000-4000-8000-000000000010","type":"document.authorized","occurredAt":"2026-04-08T15:05:00Z","documentId":"00000000-0000-4000-8000-000000000011","issuerId":"00000000-0000-4000-8000-000000000012","documentType":"INVOICE","status":"AUTHORIZED"}

: heartbeat

```

The SSE data is the exact persisted UTF-8 envelope (schemaVersion 1), not
a reconstructed status object. Heartbeats are idle comments only: they carry
no event ID or data and do not advance the cursor. The stream ends when its
verified JWT reaches exp, even if the connection is idle; authenticate and
resume with a refreshed token. The client should persist the last successfully
processed event ID and deduplicate by eventId across reconnects. Delivery is
not an exactly-once client-side guarantee.
A successful explicit unmarked issuance retry transitions the existing
document back to QUEUED; it may emit another document.queued and subsequent
document.processing event for the same document ID, not a new fiscal document.

## Durable ordering, retention and resource bounds

The V15 per-tenant head row serializes event appends until the producing
transaction commits. Reading by tenant position strictly greater than the
resolved cursor cannot skip a lower-position late commit. The server polls
PostgreSQL; there is no in-memory event history. Events are retained with
their transitions; this version has no timed eviction or deletion policy.
An operator-managed future retention policy must preserve the same
unavailable-cursor response and resynchronization semantics.

Each stream reads at most one bounded page at a time and parks when the
HTTP subscriber has no more write demand. One poll and one expiry timer
may be outstanding; no open database transaction or session waits for a
client or an idle timer. Disconnect cancels its poll/timers and clears its
page. A database interruption closes the stream; durable replay is possible
after service recovery or restart. Reverse-proxy deployments should disable
response buffering, allow idle heartbeats, and retain the bearer header.
Responses are non-cacheable.

| Configuration | Default |
| --- | --- |
| BILLING_EVENTS_PAGE_SIZE | 32 (1–100) |
| BILLING_EVENTS_POLL_INTERVAL | PT1S (50 ms–30 s) |
| BILLING_EVENTS_HEARTBEAT_INTERVAL | PT15S (at least poll interval, at most 2 minutes) |

## Reproducible local checks

```sh
./gradlew test --tests '*EventStreamResourceTest'
./gradlew clean build
```

The finite actual HTTP test opens two tenant streams, compares the SSE
framing/data with PostgreSQL, excludes historical events on a new stream,
checks idle comments, tenant isolation, no-token/role/cursor errors before
headers, bounded replay pages, a controlled held producing transaction and
late-commit ordering, disconnect cleanup and a short-lived verified token.
The test uses a two-event page, 100 ms poll and 350 ms heartbeat.

For an already running **disposable** local container stack, first run the
local guide's full walkthrough (which also invokes this check), or reuse
its synthetic invoice request for the standalone packaged reconnect check:

```sh
./scripts/local/walkthrough.sh --full
python3 scripts/local/sse-resume.py /path/to/walkthrough/invoice-request.json
```

The latter issues separate synthetic commands, disconnects after the first
event, compares replay with durable PostgreSQL bytes, restarts only that
disposable app container (retaining database and identity fixture), resumes
again, and verifies the same ordered events. It accepts the historical fail-closed
schema diagnostic or the current synthetic local authorization, never uses external services,
and reports its SOAP counters. A successful gate-only check does not imply
official fiscal XSD validation.
