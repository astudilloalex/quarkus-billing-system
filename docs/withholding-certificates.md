# ATS withholding certificates

`POST /api/v1/withholding-certificates` uses
[domestic two-source fixture](fixtures/withholding-domestic.json) and
[foreign identification fixture](fixtures/withholding-foreign-id.json).
Replace sample issuer/point UUIDs with local configured values; writer/admin
OIDC and Idempotency-Key required. Common acceptance, replay, wait and
English error contract applies. Each nested source retains its own taxes,
withholdings and payment; duplicate source type/number pairs are rejected.

Sources:
[SRI current offline sheet 2.34, ATS format 2.0.0, Annex 10](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf#page=106),
[official ATS technical sheet tables 5, 14 and 15](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/72d717c2-88ed-47b7-baba-50b87b7198b7/Ficha%20Tecnica%20Transaccional%20Simplificado%20ATS.pdf#page=81),
[pinned reference XML mapping](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/xml-builder.service.ts#L460-L581).

## Explicit supported subset

- Source type 01 (invoice) or 03 (purchase settlement) must be in the dated
  supporting document catalog. ATS table 5 support classifications 01, 02,
  03, 04, 06, 07 cover ordinary goods/services, assets and inventory;
  these pairs are allowed starting at the table's 2000-01-01 date. They
  are separate sourced application rules, never aliased to source type.
- Payment location 01 is resident/permanent establishment. Payment method
  is validated against the source-date catalog and the one payment equals
  that source's total. Nonresident payment 02 requires additional regime,
  country/treaty fields; explicitly unsupported before queuing.
- Foreign ID type 08 needs `withheldParty.subjectTypeCode`: 01 natural
  person or 02 entity (ATS table 14), not emitted for domestic IDs.
  Foreign identification does not by itself imply a nonresident payment;
  the foreign fixture is a synthetic entity with a local establishment.
- Source VAT groups use the source issue-date catalog, unique tax/rate
  group and exact base and value. Sum of bases equals source subtotal and
  subtotal plus taxes equals source total.
- Withholdings use the certificate's issue-date catalog; the initial
  safely evidenced subset is fixed VAT withholding (tax type 2). Each
  row's base is a portion of source VAT, not the original line net;
  sum of withholding bases cannot exceed source VAT. Dated unsupported
  income/ISD or conditional dividend, reimbursement, banana or foreign
  payment cases are rejected, not guessed. The existing catalog gaps
  remain documented.
- Positive source numbers retain their NNN-NNN-NNNNNNNNN form in the
  snapshot; the fiscal mapping concatenates the segments. Optional
  source accounting date and 10/37/49-digit authorization number map to
  the documented source fields. No original source row is required.

## Wire mapping

`comprobanteRetencion` 2.0.0, type 07; `infoCompRetencion` header;
`fiscalPeriod` YYYY-MM becomes MM/YYYY, relatedParty becomes SI/NO.
`docsSustento/docSustento` contains `codSustento` (support),
`codDocSustento` (type), `numDocSustento`, source date, optional source
recording/authorization data, payment location, subtotal, total,
`impuestosDocSustento/impuestoDocSustento`, `retenciones/retencion`,
and one `pagos/pago` with the source method and total. No first-row-wins
header or flat row replication. `formaPago` follows the pinned reference
and the unchanged original ATS 2.0.0 schema for
capitalization/order. Original tax and withheld tax use distinct fields.

The domestic fixture has source totals 115.00 and 57.50, two and one
withholding rows, respectively. VAT withholding amounts 1.80, 6.30 and
7.50 total 15.60; each source base and payment appears once. Rates and
dates use explicit catalog entries. Contact/named fields use the shared
additional-field policy.

```sh
./gradlew test --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Tests exercise real PostgreSQL/OIDC, actual mapper and scoped PKCS12 signer,
loopback reception and authorization, domestic/foreign ID conditions,
grouped sources, duplicate and invalid data rejection before numbering.
The original ATS 2.0.0 archive/member and current guide are byte-pinned;
actual unsigned/signed documents pass the production XML validation and
signing bridge. These are local synthetic authorizations, not live SRI.
