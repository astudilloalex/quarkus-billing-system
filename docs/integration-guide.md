# English integration guide

Use the [README](../README.md) to provision the disposable PostgreSQL/OIDC
stack and get a verified token. The business URL below is always the local
fixture service's application at `http://127.0.0.1:8080`; health and metrics
are on the separately bound management listener (9000). Never point these
fixture commands or credentials at a live SRI environment.

## Contract and initialization

The HTTP source of truth is the running OpenAPI JSON:

```sh
curl -fsS -H 'Accept: application/json' 'http://127.0.0.1:8080/q/openapi?format=json' > openapi-local.json
TOKEN=$(./scripts/local/containers.sh token billing-admin)
```

Provision an active tenant with the operator's migration role, then an
issuer, establishment and emission point through the admin API. The
disposable recipe seeds tenant `00000000-0000-4000-8000-000000000001`.
`scripts/local/walkthrough.sh` carries out the following commands with
generated synthetic values and a temporary development PKCS#12:

```sh
BASE=http://127.0.0.1:8080/api/v1
curl -fsS "$BASE/issuers" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"taxId":"0190000000001","legalName":"Demo issuer","headOfficeAddress":"Cuenca","environment":"TEST"}'
# Assign returned id to ISSUER_ID (201).
curl -fsS "$BASE/issuers/$ISSUER_ID/establishments" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"code":"001","address":"Cuenca fixture"}'
# Assign returned id to ESTABLISHMENT_ID (201).
curl -fsS "$BASE/establishments/$ESTABLISHMENT_ID/emission-points" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"code":"002","description":"Fixture counter"}'
# Assign returned id to POINT_ID (201).
```

The admin uploads the generated certificate (201):
```sh
keytool -genkeypair -alias local -keyalg RSA -keysize 2048 -dname 'CN=Synthetic local signer' \
  -validity 365 -storetype PKCS12 -keystore /tmp/billing-demo.p12
read -rs -p 'Disposable certificate password: ' P12_PASSWORD; echo
curl -fsS "$BASE/issuers/$ISSUER_ID/certificates" -H "Authorization: Bearer $TOKEN" \
  -F 'file=@/tmp/billing-demo.p12' -F "password=$P12_PASSWORD"
unset P12_PASSWORD
rm -f /tmp/billing-demo.p12
```

The roles are reader (queries), writer (reads and billing commands), and
admin (all tenant configuration and billing). The verified token's
tenant_id scopes every operation. The server rejects submitted tenant
overrides. See [auth contract](../README.md#authentication-and-tenant-provisioning)
and [sequence cutover](../README.md#fiscal-sequences-and-access-keys) before
connecting an actual issuer series.

## Document types

Replace the two synthetic configuration IDs in each complete UTF-8 request
fixture with the IDs created above; leave the dated fiscal test vectors
unchanged. Money is JSON decimal, not a quoted string; identifiers/codes
are strings and retain leading zeros.

| English POST | Fixture | Embedded XML target / selected version | Independent local assertion |
| --- | --- | --- | --- |
| /invoices | [invoice-mixed.json](fixtures/invoice-mixed.json) | factura / 1.1.0 | subtotal 34.00, total 35.50, two payment allocations |
| /credit-notes | [credit-note-zero.json](fixtures/credit-note-zero.json) | notaCredito / 1.1.0 | original 001-002-000000123, modification 19.00 |
| /debit-notes | [debit-note-zero.json](fixtures/debit-note-zero.json) | notaDebito / 1.0.0 | two ordered charges 10.10 and 2.20; total 12.30 |
| /withholding-certificates | [VAT](fixtures/withholding-domestic.json), [income + VAT](fixtures/withholding-income.json), [ISD](fixtures/withholding-isd.json) | comprobanteRetencion / 2.0.0 ATS | two sources 115.00 and 57.50, 15.60 retained |
| /dispatch-guides | [dispatch-guide.json](fixtures/dispatch-guide.json) | guiaRemision / 1.1.0 | two destinations, quantities 2.5 and 3.125, no total |

Mapping details: [invoice](invoices.md), [credit](credit-notes.md),
[debit](debit-notes.md), [withholding](withholding-certificates.md),
[dispatch](dispatch-guides.md), [XML pins](sri-xml-contracts.md).
The original selected XSDs are byte-pinned in the packaged application; see the XML source manifest.

## Issue, replay and poll

```sh
TOKEN=$(./scripts/local/containers.sh token billing-writer)
python3 - "$ISSUER_ID" "$POINT_ID" <<'PY'
import json,sys
d=json.load(open("docs/fixtures/invoice-mixed.json"))
d.update(issuerId=sys.argv[1],emissionPointId=sys.argv[2])
json.dump(d,open("/tmp/billing-invoice.json","w"))
PY
KEY=synthetic-invoice-001
curl -i "$BASE/invoices" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $KEY" \
  --data-binary @/tmp/billing-invoice.json
```

Normally expect HTTP 202, `Location: /api/v1/documents/{id}` and JSON
`{id,documentType,status,accessKey}`. Store the returned UUID. Repeating
the same request/key reuses that identity; no new sequence, signer version,
job or reception. Reusing it for changed semantic data returns 409
IDEMPOTENCY_CONFLICT. The optional `Prefer: wait=5` allows up to five
seconds of nonblocking observation; a final decision may return 200,
otherwise 202. No database transaction spans the wait.

```sh
DOC_ID=00000000-0000-4000-8000-000000000123 # replace with response id
curl -fsS "$BASE/documents/$DOC_ID" -H "Authorization: Bearer $TOKEN"
curl -fsS "$BASE/documents?documentType=INVOICE&status=AUTHORIZED&limit=20" -H "Authorization: Bearer $TOKEN"
```

GET uses only persisted evidence. Query filters include issuerId,
establishmentId, emissionPointId, documentType, status, accessKey,
issuedFrom/issuedTo and counterpartyIdentification. Pass nextCursor to
continue the same filters. Public states and status interpretation are
in the README. The detail includes original `sriMessages`,
`authorizationNumber`, `authorizedAt`, availableArtifacts and separate
local `reviewReason` or cancellation information.

Before the worker claims a document, a writer may request local
cancellation:

```sh
curl -i "$BASE/documents/$DOC_ID/cancel" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"reason":"Synthetic local correction"}'
```

This is 200 with the original cancellation on replay, or 409 once the
worker won/receipt may have started. It does not revoke a tax document.
For an exhausted or locally failed issuance that never crossed the durable
reception boundary, correct the local cause and explicitly retry:

```sh
curl -i -X POST "$BASE/documents/$DOC_ID/retry-issuance" -H "Authorization: Bearer $TOKEN"
```

202 means a fresh local job was queued or the already outstanding retry was
coalesced, using the same document, fiscal key, number and retained XML.
It returns 409 `ISSUANCE_RETRY_NOT_ELIGIBLE` if the document cannot safely
retry, including any possible previous reception. A retry queued after an
earlier claim is still not locally cancellable. See
[issuance recovery](issuance-recovery.md#terminal-issuance-failure-and-explicit-local-retry).

For an eligible received or uncertain document, enqueue/coalesce
authorization-only reconciliation:

```sh
curl -i -X POST "$BASE/documents/$DOC_ID/reconcile" -H "Authorization: Bearer $TOKEN"
```

202 means scheduled/already outstanding, not immediate SRI authorization.
An uncertain submission that reaches review can use the separate
[controlled resubmission command](issuance-recovery.md#controlled-resubmission). Ineligible states return 409. Official refusal
and original SRI Spanish messages are document evidence, not HTTP errors.
The API's problem details include stable code and field errors (400 malformed,
401 missing/invalid auth, 403 role/tenant inactive, 404 foreign/missing,
409 conflict, 413 body size, 422 fiscal validation, 503 unavailable local
contract). See [reconciliation](authorization-reconciliation.md).

## Download and webhook verification

After authorization, retrieve separate exact retained XML artifacts and
then the RIDE when ready. Use the same token:

```sh
curl -fsS "$BASE/documents/$DOC_ID/artifacts/signed-xml" -H "Authorization: Bearer $TOKEN" -o signed.xml
curl -fsS "$BASE/documents/$DOC_ID/artifacts/authorized-xml" -H "Authorization: Bearer $TOKEN" -o authorized.xml
curl -fsS "$BASE/documents/$DOC_ID/artifacts/ride-pdf" -H "Authorization: Bearer $TOKEN" -o ride.pdf
pdftotext ride.pdf -
```

The wrapper is the stored authorization element, not regenerated XML or a
SOAP envelope. Until the RIDE job commits the PDF, its download returns
404; retry GET, not issuance. Reads have no SOAP side effects.

An admin registers an approved webhook destination and stores the one-time
returned secret. The operator must configure the exact HTTPS URL before
registration. Example placeholder only (no external receiver contacted):

```json
{"name":"ERP integration","url":"https://receiver.example.invalid/billing","eventTypes":["document.authorized","document.rejected"]}
```

Verify `X-Webhook-Signature` using lowercase hex HMAC-SHA256 over the
**raw unchanged UTF-8 bytes** and the UTF-8 issued secret; use a
constant-time comparison and deduplicate by X-Webhook-Id. The durable
event envelope carries version 1 and a stable UUID across retries. Read
[webhook configuration/delivery](webhooks.md) and
[operations/audit](operations.md) for actual routes and status fields.

## Repeatable local walkthrough and evidence boundaries

```sh
BILLING_LOCAL_ENABLE_MOCK_EMAIL=true ./scripts/local/containers.sh up
./scripts/local/walkthrough.sh --full
```

The historical gate-only diagnostic for an installation missing verified pins checks the generated OpenAPI, provisions the
issuer/site/development certificate, checks preview 503, accepts one
invoice (202), waits for REVIEW_REQUIRED with the safe review reason “Verified local fiscal preparation is unavailable.” (internal PREPARATION_UNAVAILABLE),
checks three missing artifacts (404), idempotent replay (202), foreign
active tenant (404), zero SOAP calls and admin audit. It is deliberately
not a successful authorization. The full scenario requires the selected
official XSDs and checks preview 200, all six authorization wrappers,
document roots/keys/PDF text, replay, a rejected local receipt with original
SRI messages, isolated reads, mock-only email and SSE resume after restart. It uses only the standalone local SOAP
and OIDC fixtures, not external credentials.

The independently executable local tests exercise the full typed request
acceptance, mapper, actual disposable PKCS#12 signing, loopback SOAP
classification, authorization/PDF persistence and retrieval using the actual production
original XSD validation and signing bridge:

```sh
./gradlew test --tests '*IssuanceWorkflowTest'
./gradlew test --tests '*DocumentQueryResourceTest' --tests '*WebhookWorkflowTest' --tests '*AuditWorkflowTest'
./gradlew clean build
```

Original unchanged XSD validation is independently exercised on complete
unsigned and signed synthetic fixtures. A local signature/PDF or controller
comparison alone does not prove live regulatory acceptance. Before
using any actual SRI environment, verify downloaded official archive bytes,
current guide/Annex 26 and printed representation requirements, actual
dated tax catalog coverage, configured issuer/credential/number cutover,
and the selected environment/endpoints. Any live SRI submission is a
separate operator action. The [parity matrix](migration-coverage.md) states
intentional scope decisions. In addition to the five core routes, optional
#32 adds POST /purchase-settlements with its own [supplier fixture and
mapping](purchase-settlements.md); the original type-03 schema and complete
unsigned/signed fixture are verified. Optional #33 provides [explicit email delivery](email-delivery.md)
after authorization and RIDE generation. Send an empty POST
`/api/v1/documents/{id}/email-deliveries`
with a unique Idempotency-Key, then GET the receipt Location. The linked guide
provides copyable curl commands, relay settings and mock-only tests.
Optional #34 provides [tenant SSE](event-stream.md) with bearer-authenticated
GET /api/v1/events, durable Last-Event-ID resume, heartbeat and token expiry.
Follow the linked local test and packaged disconnect/restart replay commands.

The combined `--full` walkthrough now covers six fiscal types, the synthetic
rejection, explicit mock-only email and durable SSE replay across app restart.
It requires all original official schemas **and** a disposable stack created
with explicit mock-email enablement (`BILLING_EMAIL_ENABLED=true`,
`BILLING_MAIL_MOCK=true`, `QUARKUS_PROFILE=test`). When creating a new local
stack, set `BILLING_LOCAL_ENABLE_MOCK_EMAIL=true` before `containers.sh up`;
for an existing disposable stack only, set the two email values in its
private app.env, then recreate its containers without resetting its database.
The full walkthrough refuses email unless those mock-only settings are present.
Use `--gate-only` when the original schemas are absent; this verifies all
documented core/optional OpenAPI paths but does not assert fiscal authorization.


### Recorded packaged check

The clean-checkout OCI runtime from #30 (code
`027b26fff1016dda709feec489ebc54897520d76`) was started with the local
rootless Docker alternative, because Podman user namespaces are unavailable
on this executor. Running the guide's actual `--gate-only` command
against business port 8180, management 9180 and fixture 8182 succeeded.
The generated OpenAPI contained the documented core paths. Issuer,
establishment, point and generated certificate registration each returned
201, preview returned 503 FISCAL_CONTRACT_UNAVAILABLE, issuance returned
202 and settled to REVIEW_REQUIRED with the safe preparation diagnostic.
All three download requests were 404. Equivalent replay was 202 with the
same ID/key, foreign active tenant read was 404, admin audit was 200.
Fixture counters remained exactly zero before/after. Two app/DB restarts
also preserved the record (see [deployment evidence](local-deployment.md)).
That run preceded the successful retrieval and pinning of all original fiscal
archives. A new full packaged run with the real original schemas is recorded
separately; the historical diagnostic is not a successful authorization.
