# Authorization-only reconciliation

## Contract and scope

This workflow refers to the official pinned authorization WSDL from #16 and
the offline technical sheet's authorization response, not the legacy
resubmission operation. See [SOAP contracts](sri-soap-contracts.md) and
[issuance recovery](issuance-recovery.md). The earlier
[SRI offline specification 2.32, sections 5 and 7](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/29562323-2e76-42f5-abb6-cb7ac542c3c6/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.32.pdf)
describes the access key as the authorization number and the asynchronous
authorization result. The current 2.34 guide is still required for final
fiscal-contract verification. The
[pinned reference](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/sri.service.ts)
includes optional resubmission. The standalone `/reconcile` command grants lookup only.
The separately keyed [resubmit command](issuance-recovery.md#controlled-resubmission) grants a single conditional send.

For an ordinary reconciliation the worker calls only `autorizacionComprobante`, using the existing document's
tenant-scoped access key and environment. It does not send reception, allocate
another number, sign, or generate new unsigned/signed bytes. A received
document is eligible. A processing/review-required document is eligible only
if there is a durable reception marker and no definitive reception refusal.
A local preparation failure without a marker is not eligible. Terminal
documents are never revised by late/duplicate results.

| Evidence | Action |
| --- | --- |
| Zero records or only recognized pending records | Persist pending outcome, defer the same job |
| Matching `AUTORIZADO` | Require queried and embedded access key, outer and embedded environment, exact authorization number (access key), valid offset timestamp, nonempty embedded receipt and returned authorization element; store the returned element and authorize atomically |
| Matching `NO AUTORIZADO` | Require correlated embedded receipt/key and environment; reject with returned messages, not an authorized artifact |
| Identical repeated final records | Coalesce; a valid pending record alongside the same final is not contradictory |
| Contradicting final evidence, mismatched identity, unknown status, incomplete apparent final | Review; never guess which record is authoritative |
| Technical failure | Classify as transport/protocol/local preparation and use the ordinary job retry budget; do not label it a fiscal rejection |
| Existing different authorized artifact | Review; preserve the original immutable bytes |

Final-record equivalence compares status, number, original and parsed time,
environment, embedded receipt, its identity and all messages, not serializer
namespace or attribute formatting. A supplied conflicting identity is
significant even on a pending record. Missing material on a final rejection
is treated conservatively rather than inferred from the requested key.

## Persisted polling budget

Migration V11 stores one scoped `authorization_lookup_progress` row per
durable lookup job: start time, requesting actor (or scheduler), most recent
claim time, monotonically increasing claim count, last outcome and update
time. The job retains due time, transport/protocol failure count, failure
category and lease. Claim/progress are committed together. Initial automatic
cycles start at their original enqueue/due time, including queue delay.
Attempts count claims (including expired/process-interrupted claims) so a
restart cannot reset the budget. A claim after the deadline or beyond the
attempt limit performs no SOAP call. A final reply from a call already begun
can still be applied if its claim token is the owner.

| Configuration | Default | Purpose |
| --- | --- | --- |
| `BILLING_AUTHORIZATION_MAX_ATTEMPTS` | 60 | Maximum automatic lookup calls per cycle (claims counted conservatively) |
| `BILLING_AUTHORIZATION_MAX_ELAPSED` | PT24H | Maximum time to start a new call in the cycle |
| `BILLING_AUTHORIZATION_INITIAL_DELAY` | PT2S | Initial inconclusive polling interval |
| `BILLING_AUTHORIZATION_MAX_DELAY` | PT5M | Cap on exponential polling delay |
| `BILLING_JOB_MAX_FAILURES` | 5 | Separate technical failure budget |
| `BILLING_JOB_INITIAL_BACKOFF`, `BILLING_JOB_MAX_BACKOFF` | PT5S, PT5M | Technical retry timing |

A pending result consumes no technical failures. Pending due times are capped
at the cycle deadline. A technical failure follows the generic retry policy;
a retry due after the elapsed deadline cannot initiate another call. At
attempt/time exhaustion or ambiguous material the document becomes
`REVIEW_REQUIRED` with the reason in the progress row and transition source.
Terminal technical failure commits document review with the job's FAILED or
EXHAUSTED update. No automated recovery of an old issuance claim reopens a
completed review budget. An explicit later manual cycle may resolve the
uncertainty.

## API and concurrency

`POST /api/v1/documents/{id}/reconcile` takes no request body. Writer or admin
required; tenant comes from verified OIDC. It returns 202 with the existing
document status and `Location: /api/v1/documents/{id}`. Return 404 for missing
or foreign IDs, 403 for a reader, 409 for terminal or ineligible states.
Outstanding lookup work coalesces without accelerating its due time or
resetting its attempt/elapsed budget. Once a prior cycle is finished, a manual
request starts a fresh one and records its requesting subject; scheduler
cycles use `billing-worker`. Transition history records that actor and the
authorization outcome source.

Transactions lock document -> lookup job -> progress on manual enqueue and
lookup result application. Lookup claim takes only the job and progress row.
Issuance claim locks a document only while QUEUED, by a state-filtered query,
so lookup result and mixed claim batches do not invert these locks. The
worker performs no networking inside a persistence transaction. A replaced
token cannot mutate progress, artifact or document; an expired unreplaced
token may commit a finished reply. The same transaction stores the immutable
authorization element, state, history and progress. A test-injected failure
after the actual transition rolls all of these writes back.

## Local proof

The following uses the disposable PostgreSQL database and local OIDC fixture
described in the project setup. The tests use actual pinned SOAP bindings
against a loopback responder. Signed receipt bytes are explicitly synthetic
preparation fixtures until #13 and #14 are integrated. No live SRI calls.

```sh
./gradlew test --tests '*AuthorizationDecisionTest' --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Fixtures: `src/test/java/com/astudillo/billing/reconciliation/domain/AuthorizationDecisionTest.java`
and `src/test/java/com/astudillo/billing/issuance/application/IssuanceWorkflowTest.java`.
They cover zero then authorization, repeated identical finals, rejection,
contradiction, wrong environment, attempt/time exhaustion, ordinary technical
retry exhaustion, authenticated concurrent manual resume, no reset on
coalescing, stale/reclaimed token, slow current authorization, review after
uncertain reception, immutable artifact conflict, and real atomic rollback.
The responder counts reception and authorization separately, and the lookup
test gateway forbids reception.
