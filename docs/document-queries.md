# Local document search and downloads

All three billing roles read the authenticated tenant's local documents.
These routes deliberately have no SRI, signing, job scheduler or renderer
dependency. They never submit, reconcile or generate an artifact.

- `GET /api/v1/documents`: filters issuerId, establishmentId,
  emissionPointId, documentType, status, exact accessKey, inclusive
  issuedFrom/issuedTo (ISO dates) and exact counterpartyIdentification.
  A guide matches any recipient once, even when several recipients have
  the same ID. A foreign issuer/filter produces an empty page, not
  information about its documents.
- `GET /api/v1/documents/{id}`: expanded version of the existing issuance
  Location. The acceptance/reconcile responses now use an application-base
  relative URI so Quarkus does not duplicate the `/api/v1` prefix. Scalars include immutable fiscal identity, sequence,
  environment, dates, authorization number/time (null when absent).
  Includes the accepted issuer snapshot, English type-specific fiscalData,
  available artifact kinds, original SRI diagnostics and separate English
  review reason when relevant. No recomputation or signing secrets.
- `GET /api/v1/documents/{id}/artifacts/{kind}`: exact stored bytes only.
  Kinds unsigned-xml, signed-xml, authorized-xml (application/xml) and
  ride-pdf (application/pdf). Authorized XML is the stored SRI wrapper
  including signed receipt, not the signed receipt alone. Missing/foreign
  document or missing/unsupported artifact returns 404. Filename derives
  from server UUID and kind; no storage path or external URL.

Pagination uses `accepted_at DESC, id DESC`, returned as createdAt.
Default limit 20, max 100. The opaque versioned URL-safe cursor contains
the last returned time (microsecond precision) and UUID; the next request
must use the same filters. Every query binds tenant and all filter values,
and retrieves at most limit+1 scalar rows. Bad cursor/UUID is 400;
unsupported enum, invalid date/range or limit is 422. Empty result:
`{"items":[],"nextCursor":null}`.

Example using a local OIDC fixture token:

```sh
curl -fsS -H "Authorization: Bearer $TOKEN" \
  "$BASE/api/v1/documents?status=AUTHORIZED&issuedFrom=2025-02-01&issuedTo=2025-02-28&limit=20"
curl -fsS -H "Authorization: Bearer $TOKEN" \
  "$BASE/api/v1/documents/$DOCUMENT_ID/artifacts/authorized-xml" -o authorized.xml
```

Migration V12 adds an immutable tenant/document-scoped counterparty search
projection derived from accepted buyer, retained party, or guide recipient
snapshot fields, backfilled for existing snapshots. Unique identification
per document, scoped exists query and descending composite index prevent
duplicate guide results. New documents and their projection commit in the
same transaction. List projections do not load snapshot or artifact bytes.
Only the detail query reads fiscal data and artifact metadata; download
loads one requested immutable artifact. A previous lookup review reason
remains visible while an explicit new manual cycle is pending.

Local proof (synthetic PostgreSQL and OIDC):

```sh
./gradlew test --tests '*DocumentQueryResourceTest' --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Two tenants with identical creation times, duplicate guide recipient IDs,
all filters, cursor ties, original-language rejection diagnostics, all
roles, 404 isolation, exact signed/wrapper/PDF bytes and the actual issued
Location are tested. PDF bytes in the storage fixture are synthetic, not
a RIDE rendering claim (#27). Repeated status/list/download reads after
actual schema-validated, scoped signed issuance and local SOAP authorization do not
increase either network operation count. The original SRI baselines are
byte-pinned; the synthetic local authorization is not live SRI acceptance.
