# Local queued cancellation

`POST /api/v1/documents/{id}/cancel` is a writer/admin operation with
`{"reason":"Duplicate entry discovered before submission"}`. After
trimming, the reason must contain 1–250 characters. Actor/tenant come from
verified OIDC. Returns 200 `{id,status:"CANCELLED",cancelledAt}`; valid
replays return the original timestamp and preserve the first actor and
reason, regardless of the replay reason. Malformed JSON/UUID is 400,
invalid reason 422, reader 403, missing or foreign document 404.
A worker-won or otherwise noneligible state returns 409 with
`DOCUMENT_NOT_CANCELLABLE`.

Only an original ISSUANCE job with QUEUED status and zero attempts
can be retired; document must still be QUEUED, its issuance metadata
must exist, phase must be NOT_STARTED, and no reception marker may
exist. The transaction locks issuance job -> document -> metadata,
the same order as initial worker claim. It changes the job to CANCELLED
and the document to CANCELLED with append-only local history in one
commit. Worker claim uses SKIP LOCKED and excludes CANCELLED work.
A failed transition rolls the job update back. No number, key, idempotency
record, fiscal evidence, or existing artifact is removed or reused.
The original event's timestamp, reason and actor appear in the expanded
read-only detail, separate from SRI diagnostics.
An explicitly [retried issuance](issuance-recovery.md#terminal-issuance-failure-and-explicit-local-retry)
may be QUEUED again, but is not the never-claimed original job and remains
ineligible for local cancellation.

This is **only a local action before transmission**. It is not recipient
approval, fiscal annulment, cancellation of an authorized SRI document
or a live SOAP operation. See [migration coverage](migration-coverage.md),
[reference annulment workflow](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/sri.service.ts)
and [SRI annulment guidance](https://www.sri.gob.ec/detalle-noticias?idnoticia=1160&marquesina=1).

```sh
./gradlew test --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Real disposable PostgreSQL V13, local OIDC, paused scheduler and loopback
SOAP tests cover two controlled transactions for both lock orderings;
cancellation commits first (worker cannot claim), or worker claims first
(losing API 409; worker alone can send). Replays preserve exactly one
event, timestamp, actor and reason; cancelled number stays allocated and
same issue key returns the original cancelled document. Foreign/reader
access and invalid reasons are rejected. PROCESSING, RECEIVED, AUTHORIZED,
REJECTED and ambiguous REVIEW_REQUIRED cannot become locally cancelled.
No extra reception or annulment request is issued.
