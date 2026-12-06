# Optional explicit email delivery (#33)

Email delivery is deliberately separate from fiscal issuance. It never changes
the fiscal status, calls SRI, renders another RIDE, or modifies an artifact.
It sends only the retained authorized wrapper and RIDE bytes to the **single
recorded recipient**. Invoice/credit/debit note use the buyer, purchase
settlement the supplier, withholding the withheld party, and a dispatch guide
must have exactly one recipient. A conservative single ASCII mailbox is
required; address lists, display names, multiple recipients, and absent or
invalid addresses are not accepted. No request address or template override
is allowed.

## HTTP contract

Once the document is AUTHORIZED and both artifacts are available:

```sh
BASE=http://127.0.0.1:8080/api/v1
# TOKEN: authenticated writer or administrator, DOCUMENT_ID: local authorized fixture
curl -fsS -D /tmp/local-email-headers -X POST \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: synthetic-email-1" \
  "$BASE/documents/$DOCUMENT_ID/email-deliveries"
# 202, Location: /api/v1/documents/{id}/email-deliveries/{deliveryId}
curl -fsS -H "Authorization: Bearer $TOKEN" \
  "$BASE/documents/$DOCUMENT_ID/email-deliveries/$DELIVERY_ID"
```

POST requires an empty body. GET permits reader/writer/admin for the same
tenant. Errors include 404 for a foreign or missing document/delivery,
409 `ARTIFACTS_NOT_READY`, 422 `RECIPIENT_EMAIL_UNAVAILABLE`, 400 missing or
malformed idempotency key, and 503 `EMAIL_DELIVERY_UNAVAILABLE` if a new
delivery is not enabled. An identical key for the same document returns
the original delivery ID and its current status, including after terminal
completion. A new key is an intentional new send, not a retry of the previous
delivery.

The receipt exposes safe timestamps, an attempt counter, and a stable
Message-ID but not a recipient address, key digest, or attachment bytes.
Statuses:

- QUEUED: waiting for a worker or a bounded proven pre-handoff retry.
- SENT: accepted by the SMTP relay, **not** evidence of downstream mailbox
  delivery, receipt, or opening.
- FAILED: terminal local failure or exhausted clearly pre-handoff failures.
- REVIEW_REQUIRED: an outcome that may have been handed off to the relay.

V18 persists one permanent idempotency record and queues the existing
PostgreSQL job in the same transaction. Each SMTP call first commits a
claim-token handoff marker and stable Message-ID. Attachments are exactly
`{accessKey}.xml` (application/xml) and `{accessKey}.pdf` (application/pdf).
If a worker loses ownership after marking a handoff, a new worker never
automatically sends that delivery again. Only typed connection-establishment
failures are retried; generic I/O, an overall deadline, a connection loss or an
SMTP response whose phase is uncertain becomes REVIEW_REQUIRED. Failure
messages from remote servers are not stored or logged. The existing job
retry budget/backoff applies. An operator investigates an ambiguous handoff
before deciding whether a deliberately new key is appropriate.

## Deployment settings

This optional feature is **disabled by default**. A deployment configures its
own approved relay and sender, not a caller-supplied destination. The default
production transport requires STARTTLS; use a configured trusted TLS
configuration for your relay. Do not disable TLS outside a disposable local
sink. Configure credentials via deployment secrets, not the database or source.

| Environment setting | Default / purpose |
| --- | --- |
| BILLING_EMAIL_ENABLED | false (must be explicitly true to queue a new send) |
| BILLING_EMAIL_MESSAGE_ID_DOMAIN | billing.invalid; set an operator-controlled message-ID domain |
| BILLING_EMAIL_HANDOFF_TIMEOUT | PT20S; unknown timeout outcome is REVIEW_REQUIRED |
| BILLING_MAIL_FROM | billing@example.invalid (replace with approved sender) |
| BILLING_SMTP_HOST / BILLING_SMTP_PORT | 127.0.0.1 / 1025 |
| BILLING_SMTP_START_TLS | REQUIRED |
| BILLING_MAIL_MOCK | false; true only for a local disposable runtime |
| QUARKUS_MAILER_USERNAME / QUARKUS_MAILER_PASSWORD | relay authentication, deployment secrets |
| QUARKUS_MAILER_TLS_CONFIGURATION_NAME | optional named trusted Quarkus TLS configuration |
| BILLING_JOB_MAX_FAILURES / INITIAL_BACKOFF / MAX_BACKOFF | 5 / PT5S / PT5M |

One submission per attempt, with keep-alive/pipelining disabled. Mailer and
SMTP protocol logging are suppressed, including mock-recipient logs. See the
[Quarkus 3.40 Mailer guide](https://quarkus.io/version/3.40/guides/mailer-reference/).
The packaged local OCI recipe explicitly disables new email requests in its
newly generated settings unless BILLING_LOCAL_ENABLE_MOCK_EMAIL=true was
explicitly selected when creating the disposable stack. Its test profile
always uses the mock mailbox. To test mail in a
disposable development runtime, use BILLING_EMAIL_ENABLED=true,
BILLING_MAIL_MOCK=true and synthetic .invalid addresses; never real recipient
addresses. All automated acceptance uses the Quarkus mock mailbox, not an
external SMTP service.

## Local verification

```sh
./gradlew test --tests '*IssuanceWorkflowTest.email*'
./gradlew clean build
```

The tests use real tenant-scoped HTTP, PostgreSQL V18, the existing local
synthetic authorization and PDF fixture, and the Quarkus MockMailbox. Verify
one message after concurrent acceptance/replay, exact recipient and two
attachment byte arrays, MIME names/types and the stable encoded Message-ID.
The controlled clock drives the transient attempt, retry, exhausted budget,
uncertain result and 61-second reclaim of a 60-second marked handoff. Missing
PDF/email, invalid/ambiguous address, submitted override and tenant isolation
are tested. The fiscal state and artifacts remain unchanged. The fiscal authorization fixture now uses the actual original XSD validation
and scoped signer with a local SOAP stub; no live SRI or external mail is
part of this evidence.
