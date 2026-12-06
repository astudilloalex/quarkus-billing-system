# Dispatch guides

`POST /api/v1/dispatch-guides` accepts the complete
[two-recipient fixture](fixtures/dispatch-guide.json) or
[guide without supporting references](fixtures/dispatch-guide-no-reference.json).
Replace the sample issuer/point UUIDs with local configured values, use a
writer/admin OIDC token and Idempotency-Key. Common 202/200, Location,
replay and English error contract applies. No price/tax/total inputs.

The first profile requires issueDate equal to transportStartDate; the access
key carries that date and type 06. End must not precede start. Both dates
are actual ISO local dates. The carrier and each recipient are validated
using their stated identification type (not an assumed national ID).
Vehicle plate accepts up to 20 alphanumeric/hyphen characters. Each
recipient has its own address, free-text transfer reason, optional route
and destination establishment/customs data, optional supporting document,
and nonempty ordered goods. Quantities are positive exact decimals with at
most six decimal places. Product/auxiliary/description and named item
attribute bounds are shared with invoice details, without monetary fields.

Source: [SRI current offline specification 2.34, Annex 3 guide 1.1.0](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf#page=70),
[pinned reference mapper](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/xml-builder.service.ts#L603-L731),
[official fiscal archives](https://www.sri.gob.ec/facturacion-electronica).

- Root `guiaRemision` 1.1.0; `infoGuiaRemision` includes departure,
  carrier name/type/number, accounting fields, transport dates and plate.
- Each `destinatarios/destinatario` includes recipient number, legal
  name, address, reason, customs/establishment/route and its own details.
  Declared recipient ID type and contact data remain in the accepted
  English snapshot; do not insert unsupported recipient fiscal nodes.
- A supportingDocument is optional and belongs to that recipient only.
  This profile supports ordinary invoice or purchase-settlement source
  references validated against the dated catalog. Supply a fixed-width
  number, actual source date no later than start, optional 10/37/49-digit
  authorization. A 49-digit key is checked for modulus and source
  date/type/number correlation. Map only to that recipient's
  `codDocSustento/numDocSustento/numAutDocSustento/fechaEmisionDocSustento`.
  No fabricated invoice number or authorization for a guide without a
  source reference.
- Items map to `codigoInterno/codigoAdicional/descripcion/cantidad`
  and optional named detail attributes. Named document-level additional
  fields use the shared conservative provider-reserving policy.
  Recipient contact data is not copied into undocumented fiscal nodes.

```sh
./gradlew test --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Real PostgreSQL/OIDC tests verify a RUC recipient and a national-ID recipient,
different ordered goods and quantities, dates/access key, source placement,
no-source case, no monetary fields, replay, scoped real signer and loopback
reception/authorization. Mismatched dates, wrong declared ID, missing/zero
items, unsupported price field or invalid authorization key fail before
numbering/document/job. The selected original guide 1.1.0 XSD and current
technical guide are byte-pinned. The enclosing destinatarios sequence is
unbounded in the original schema; both recipients and the no-reference
case pass full unsigned and signed validation using the real preparation
bridge. No fiscal fields or constraints are manufactured.
