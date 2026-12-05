# Credit notes

`POST /api/v1/credit-notes` accepts the
[complete zero-rate fixture](fixtures/credit-note-zero.json) or
[taxable fixture](fixtures/credit-note-taxable.json). Replace the sample
issuer and emission-point UUIDs with the appropriate local configuration,
authenticate as a writer/admin, and supply a unique `Idempotency-Key`.
All amounts are exact JSON numbers; the referenced number and codes are
strings. Use the common 202/200, Location, replay and 400/404/409/422 contract.

The supported adjustment profile references an ordinary invoice (type 01).
The number must preserve its three, three and nine digit segments; an
actual original date may not postdate the adjustment. The reference is
external fiscal data, not a foreign key to a new-system invoice. Issuing a
credit never changes the original document lifecycle. Credit magnitude is
positive and its own fiscal sequence has type 04.

Source: [SRI offline specification 2.32, Annex 1 credit note and Annex 3
version 1.1.0](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/29562323-2e76-42f5-abb6-cb7ac542c3c6/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.32.pdf#page=72).
The Annex 1 note uses the original supporting document's issue date for
VAT. Accordingly the shared dated VAT lookup uses that original date; buyer
identification is checked at the adjustment date. No unavailable rate is
guessed. See [reference DTO](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/dto/nota-credito.dto.ts)
and [official download index](https://www.sri.gob.ec/facturacion-electronica).

- `notaCredito` 1.1.0, `infoNotaCredito`, and the standard shared tax header.
- `modifiedDocument.typeCode/number/issueDate` map to
  `codDocModificado/numDocModificado/fechaEmisionDocSustento`.
- `reason` maps to `motivo` (max 300 characters).
- Line `productCode/auxiliaryCode` maps to `codigoInterno/codigoAdicional`,
  not invoice element names. Shared quantities/prices, absolute discount,
  line tax validations, grouped tax totals and positive adjustment amount
  follow [invoice shared rules](invoices.md). Header amounts are
  `totalSinImpuestos` and `valorModificacion`; no invented payment flow.
- Buyer contact/address is retained in the accepted snapshot and converted
  to named additional fields, not unsupported buyer header nodes.

The zero fixture has net 19.00, discount 1.00 and credit 19.00. The taxable
fixture references a source issued 2025-02-07, inside the cataloged 15% VAT
period: net 19.00, tax 2.85, credit 21.85. All fixtures are synthetic.

```sh
./gradlew test --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Tests use real PostgreSQL, OIDC, the actual mapper and scoped PKCS12 signer,
and loopback SOAP with authorization-only reconciliation. The mapper
serialization/issuance test preparation explicitly does not substitute for
official fiscal XSD validation. Original 1.1.0 ZIP and current guide are
still required; full unsigned/signed validation and actual production
workflow remain merge gates.
