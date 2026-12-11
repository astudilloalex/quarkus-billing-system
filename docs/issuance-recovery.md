# Shared idempotent issuance and reception recovery

## Acceptance transaction

The typed issuing endpoints use the common issuance service, passing only
the authenticated tenant/actor, issuer and emission-point UUIDs, document type,
ISO issue date and normalized client business fields. The request needs a
nonblank `Idempotency-Key` (at most 256 characters). Its SHA-256 is scoped by
tenant, issuer and document type. The command fingerprint has a versioned,
typed canonical encoding: object keys sorted, array order preserved, decimals
normalized without binary floating-point conversion, strings and numbers
distinct. It excludes headers and server-assigned fields. A replay with the
same fingerprint returns the original document identity; different business
data returns the stable conflict `IDEMPOTENCY_CONFLICT`.

Issuer ownership is checked before reading an existing key. Replay of a
committed command bypasses mutable certificate, issuer/location and catalog
checks. A new candidate first preflights the active credential outside a
database transaction (including PKCS#12 unlock). The subsequent transaction
reserves the scoped key using a unique constraint and deferred document
foreign key. Concurrent reservations either create the one row or observe
the committed winner before allocating another number; a replay ignores a
preflight failure even if configuration changed during the race.

For the newly reserved key, lock the issuer, establishment and point in
parent-to-child order, enforce active ancestry and the exact preflight
certificate version, then run the type-specific fiscal validator. The issuer
lock serializes certificate rotation and issuer updates. Allocate the
physical fiscal sequence, generate the access key, insert the immutable
accepted snapshot/document and its QUEUED history, persist the selected
certificate UUID, and enqueue one issuance job inside the same transaction.
Failure rolls back the reservation, sequence, document, metadata and job.
No signing calculation or network call occurs inside that transaction.

Default acceptance returns HTTP 202 with the document's stable
`/api/v1/documents/{id}` Location and the four common status fields.
`Prefer: wait=5` waits only after commit, using nonblocking timers and an
elapsed-time deadline, and returns 200 for a finished decision
(AUTHORIZED, REJECTED, CANCELLED or REVIEW_REQUIRED) or 202 for pending work.
REVIEW_REQUIRED is an explicit stop-automatic-polling decision, not a fiscal
rejection. The authenticated GET status resource is tenant-scoped and read-only.

The [pinned reference dispatch](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/sri.service.ts)
uses direct synchronous issuance or a BullMQ job containing the request DTO.
This implementation retains the contractual default durable acceptance with
optional bounded waiting, one immutable document identity and a PostgreSQL
job containing only a reference. Issuing endpoint request contracts belong
to the later type-specific stories.

## Worker and durable send boundary

The queue claim and document transition from QUEUED to PROCESSING are
committed in one short transaction. The lock order for issuance is **job
row -> document row -> issuance metadata**. Story #26 must use the same
order for cancellation. A pre-claim cancellation cannot be sent.

The worker checks the current unexpired token before preparation writes.
Unsigned and signed XML are immutable artifacts; local preparation and signing
run outside transactions, and already committed bytes are reused on recovery.
A signing computation interrupted before its bytes are committed may be
recomputed; an existing committed signed artifact is not replaced or signed
again.

Before any external operation, the worker takes an atomic one-time send
permission in a short transaction: lock the current claim and document,
verify PROCESSING and an absent marker, retrieve the stored signed bytes,
recheck the unexpired lease, and commit the reception timestamp and token.
Only the caller receiving SEND permission may invoke reception with those
exact bytes. An expired or replaced claim cannot authorize transmission.
An additional current-claim check after permission commits avoids starting a
call on a known expired lease.

A marker is never reset, even if the process dies between its commit and the
first network byte. Every recovered marked job enqueues/coalesces lookup of
the original access key; it cannot transmit reception again. An abandoned
pre-marker handler reports LostOwnership to the job runner rather than
finalizing an unperformed operation. The expired claim remains recoverable.
The only response eligible to update the document belongs to the original
marker token, and its short outcome transaction preserves a newer terminal
document decision. Job finalization independently remains token-fenced.

A correlated positive receipt is recorded with the RECEIVED transition and
authorization-lookup enqueue in one transaction. For local response
classification we used [SRI offline sheet 2.32, section 11, pages 35–37](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/29562323-2e76-42f5-abb6-cb7ac542c3c6/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.32.pdf#page=35):
correlated explicit DEVUELTA with documented reception business errors
(26, 28, 35, 36, 47, 48, 49, 65, 67, 82, 92) is a local definitive rejection.
Codes 43 (key registered), 70 (key still processing), and conservatively 45
(sequence already registered) schedule lookup against the original key.
Code 50, unknown or incomplete/error-contradicting evidence, and any
ambiguous transport/protocol response also schedule lookup. The original
messages/codes are preserved. If prior evidence or identity cannot establish
a definitive rejection, do not invent one. Current sheet 2.34 review remains
part of final official acceptance.

The pinned reference's [retry and synchronization flows](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/sri.service.ts)
may resend a stored signed XML for pending or returned records. This
automatic worker recovers a marked issuance by authorization lookup. Operators can
request a [controlled resubmission](#controlled-resubmission) for an unresolved transmission. Non-retryable local XML/signing preparation
failures move the document to REVIEW_REQUIRED with a bounded review reason
and without transmission. Technical transaction failures can still use the
durable job retry budget; a persisted marker always survives that retry.

## Terminal issuance failure and explicit local retry

The technical failure budget (default `BILLING_JOB_MAX_FAILURES=5`) counts
failed handler executions, not SRI transmissions. Recoverable failures leave
the job queued with backoff; an expired lease is still recoverable. A job
becoming FAILED (non-retryable) or EXHAUSTED uses the issuance
`JobTerminalFailureHook` in the **same transaction** as the token-fenced
terminal job update:

| Persisted evidence | Terminal issuance decision |
| --- | --- |
| PROCESSING, before any reception marker | Keep the failed/exhausted job; record LOCAL_FAILURE with ISSUANCE_TECHNICAL_FAILED / ISSUANCE_TECHNICAL_EXHAUSTED, and transition to REVIEW_REQUIRED with worker history and event. |
| PROCESSING with marker, or RECEIVED | Preserve the marker and any reception outcome; mark a marker-only outcome UNCERTAIN and enqueue/coalesce authorization lookup of the original key. No reception replay. |
| Already REVIEW_REQUIRED or terminal | Preserve the newer decision; never reopen a completed automatic lookup budget. |

The hook locks job -> document -> metadata and accepts only the still-owned
token (expiry by itself does not discard a completed result). A failure to
persist the review or lookup handoff rolls back the job update as well. The
authorization workflow's own bounded budget handles uncertainty after the
handoff; a technical failure alone is never a fiscal rejection.

`POST /api/v1/documents/{id}/retry-issuance` is a writer/admin command,
with no request body, for a document whose local issuance can be proven not
to have reached the reception boundary. It returns HTTP 202 and the existing
`{id,documentType,status,accessKey}` with its usual Location. It accepts:

* REVIEW_REQUIRED with a previous FAILED or EXHAUSTED issuance job, or
  a completed local preparation failure (LOCAL_FAILURE).
* A legacy PROCESSING orphan with a FAILED/EXHAUSTED issuance job and no
  outstanding issuance work.
* A repeat request for an already restarted, outstanding unmarked issuance
  cycle (QUEUED or PROCESSING), which returns the existing status.

In all cases the metadata must exist, have no durable reception marker,
and be in NOT_STARTED or LOCAL_FAILURE. A new cycle requires no outstanding
issuance job. Even an expired CLAIMED job is outstanding. With a new retry,
the local phase and active review diagnostic are reset, a new job with a
fresh failure budget is inserted, and the document returns to QUEUED in
one transaction. The previous jobs and transitions remain intact; the
manual transition records the verified requesting actor, prior review
reason if present, correlation and event. The original idempotency key,
document ID, sequence, access key, fiscal snapshot, pinned certificate and
any existing unsigned/signed XML are unchanged. Correct the local cause
before requesting another cycle; this is not an edit or a way to replace
fiscal bytes or select a different certificate.

Concurrent commands serialize on the document. They only read existing
issuance job statuses while holding the document lock; they never take an
existing issuance job lock in reverse order. The outstanding-job uniqueness
constraint remains the persistence backstop. Coalescing does not change the
current job's due time, attempts or failure budget. Local cancellation still
requires a never-claimed **original** issuance, not a retry that is QUEUED.

Missing/foreign document: 404; missing command permission: 403; otherwise
ineligible (including a marked, RECEIVED, terminal or initial active
issuance): 409 `ISSUANCE_RETRY_NOT_ELIGIBLE`. A possible previous reception goes through
[authorization reconciliation](authorization-reconciliation.md).
Ordinary replay of the original issuing endpoint with the same
Idempotency-Key remains read-only and does not retry anything.

## Controlled resubmission

After automatic reconciliation leaves an uncertain transmission in `REVIEW_REQUIRED`,
a billing writer or admin can request one recovery attempt:

```http
POST /api/v1/documents/{id}/resubmit
Authorization: Bearer <token>
Idempotency-Key: <unique recovery command key>
```

The command takes no body. HTTP 202 returns the existing document status and Location.
Retry the HTTP command with the **same** key after a timeout. Its result remains
idempotent after completion. A new key during an outstanding recovery returns 409.
An operator can request a new cycle after an inconclusive cycle ends if the document
still meets the eligibility checks. The original issuer job must have finished.

A fresh lookup must return the original key and explicitly report zero records.
The worker then takes a separate durable permit and sends the stored signed bytes
to the original environment. A process that loses its lease resumes with lookup.
The committed permit can be consumed only once per command. The original marker,
number, access key, signature and document ID are retained. Track the document at
its Location until authorization or review. A recovery receipt starts a bounded
authorization polling budget, including when the first lookup used the last attempt.

| SRI evidence | Operator action |
| --- | --- |
| Authorized or definitively refused | Use the correlated authorization result. |
| Received, in process (70), or key registered (43) | Consult the existing key. |
| Sequence registered (45) | Check the issuer's sequence and the corresponding SRI registration. |
| Lost response with an empty lookup and no registration evidence | Request controlled resubmission of the original XML. |
| Lookup failed, malformed, or returned conflicting evidence | Inspect the lookup result and resolve the uncertainty. |

Recovery attempts are recorded in `billing.authorization_lookup_progress` with
the actor, job, hashed command key, send token, timestamp, classified receipt
and SRI messages. A positive or contradictory authorization record blocks future
resubmissions even if a later lookup is empty. Older lookup rows retain only
their last classification. When reviewing a historical incident, use any known
SRI processing or registration response as grounds to continue lookup.

The SRI offline biller manual describes resending after transmission without a
response (section 9.2.1, p. 92). Technical sheet 2.34 covers registered keys and
sequences, waiting on code 70, uniqueness, and a single authorized result
(pp. 37–39 and 142). [Offline biller manual](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/e8348f86-ea45-45fa-8b14-214adebca38a/Manual%2Bde%2BUsuario%2BFacturador%2BElectr%EF%BF%BDnico%2BGratuito%2BOffline.pdf#page=92) · [SRI technical sheet](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf#page=37)

## Local verification

```sh
./gradlew test --tests '*CommandFingerprintTest' --tests '*ReceptionDecisionTest' --tests '*IssuanceWorkflowTest' --console=plain
```

Use disposable PostgreSQL and the local OIDC fixture from the README. The
HTTP fixture command mapper and preparation implementation in test sources
are deliberately synthetic. They are not production billing endpoints
or replacement fiscal XSDs. The tests use the **actual pinned-WSDL SOAP
gateway** and a loopback responder which counts and captures complete
requests. They exercise concurrent acceptance, rollback after actual
enqueue, scoped replay after configuration changes, default and bounded-wait
HTTP results, one-time marker CAS with competing claims, lease expiry,
cancellation before claim, and process loss on both sides of reception.
In the lost-response crash case, the responder observes exactly one
transmitted receipt even after recovery and further worker ticks; the
existing signed bytes and access key are unchanged and one lookup is queued.
The issuance failure/retry tests also exercise five actual handler failures,
FAILED versus EXHAUSTED, token fencing, atomic rollback of a failure or retry,
legacy orphan recovery, concurrent authenticated retries on one fiscal
identity, exact artifact reuse, and marked exhaustion both before a first
network byte and after a lost reception reply. They check that ongoing
lookup budgets coalesce and reviewed/authorized documents do not reopen.

The production `XmlSigningPreparation` bridge now connects #13's FiscalXml
and #14's FiscalSigner. It validates any recovered
unsigned artifact before signing, pins tenant/issuer/certificate-version
scope, and requires FULL_SCHEMA for signed bytes before send permission.
Missing official resources, invalid XML, provider configuration and
credential failures become explicit local review reasons. No fake
preparation is installed outside tests. The original fiscal XSDs are now
byte-pinned and baseline signed fixtures pass full validation (#13/#14).
The workflow rejects an incompatible configured issuer RUC before sequence
allocation and job enqueue (the selected original XSDs require 13 digits
ending in 001, not a generic taxpayer checksum). Type-specific production
wire mappings and their full local HTTP/SRI walkthrough are supplied by
the issuing stories.
