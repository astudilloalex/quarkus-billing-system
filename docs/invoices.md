# Sales invoice and unsigned preview

## API

`POST /api/v1/invoices` accepts the complete English body in
[zero-rate fixture](fixtures/invoice-zero.json). Replace the sample issuer and
emission-point UUIDs with those returned by the configuration API in the
authenticated tenant; use a synthetic local OIDC identity and PKCS12
credential as described in the setup. Supply a nonblank `Idempotency-Key`
and optionally `Prefer: wait=5`. The common workflow returns 202 with
Location and the status resource, or 200 if the bounded wait obtains a
finished decision. Different data under an accepted key returns 409.

`POST /api/v1/invoices/preview` takes the same body with a required positive
nine-digit string `previewSequence` (e.g. `000000042`). It needs writer/admin
access but not a signing credential or idempotency key. It always uses
TEST (1), numeric code `00000000`, and the supplied preview sequence.
The response is unsigned `application/xml` with `Cache-Control: no-store`.
It never writes sequences, documents, idempotency keys, artifacts, jobs, or
calls SRI. Issuance rejects `previewSequence` and allocates its own number.
A missing verified XML contract returns 503, not unvalidated preview XML.

## Supported business profile and wire mapping

Sources: [SRI offline specification 2.32, Annex 3, invoice 1.1.0](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/29562323-2e76-42f5-abb6-cb7ac542c3c6/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.32.pdf#page=66);
[pinned reference invoice DTO](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/dto/factura.dto.ts);
[official current download index](https://www.sri.gob.ec/facturacion-electronica).
Original fiscal archive and current 2.34 technical guide are still pending;
these mappings/limits are based on the earlier evidenced profile, and full
official XSD validation is a merge gate.

| English field | XML element / policy |
| --- | --- |
| Common issuer/location and date | Trusted snapshot and allocated identity in `infoTributaria`; date in `infoFactura/fechaEmision` |
| Buyer identification and name | `tipoIdentificacionComprador`, `identificacionComprador`, `razonSocialComprador` (300 characters; IDs preserve leading zeros, up to 20) |
| Buyer address | `direccionComprador`, max 300 characters |
| Buyer email / phone | Named `campoAdicional` entries Email and Teléfono, contact lengths 254/30 |
| dispatchGuideNumber | `guiaRemision`, fixed NNN-NNN-NNNNNNNNN |
| productCode / auxiliaryCode | `codigoPrincipal` / `codigoAuxiliar`, max 25 |
| description | `descripcion`, max 300 |
| quantity / unitPrice | `cantidad` / `precioUnitario`, max six decimals and 12 integer digits |
| discount | `descuento`, absolute; at most gross line value |
| taxes | One evidenced VAT classification per line; exact dated rate, base, amount, ordered `impuestos/impuesto` |
| attributes | `detallesAdicionales/detAdicional` name/value attributes; max 3 entries per line, max 300 characters each |
| payments | `pagos/pago`, method code and total; sum equals payable amount |
| term / timeUnit | `plazo` / `unidadTiempo`; both or neither, positive integer term, DAYS/MONTHS/YEARS map to dias/meses/años |
| additionalFields | `infoAdicional/campoAdicional` with name and value; max 300 each, names unique ignoring case, 14 client/contact fields by conservative application policy (reserve a slot for configured provider) |

The issuance profile is ordinary USD sales, zero tip, VAT-only. Export,
reimbursement, subsidy, tax-on-tax, presumptive withholding and other
conditional profiles require separate evidenced rules. Unknown fields and
unavailable dated codes fail before acceptance. The server never accepts
client-supplied fiscal identity, totals, signature or provider RUC.
Provider identification is configuration-only and its authoritative spelling
must be verified from Annex 26. Application caps are 1,000 lines and 100
payments; the exact selected XSD remains authoritative.

Line net is quantity × unit price − discount, rounded according to the
shared exact-decimal rule. The tax base and calculated tax must equal
each submitted amount; header groups are keyed by tax/rate code and sums
are computed from rounded line amounts. Total is net plus tax, payments
must reconcile. Numeric JSON tokens are required (not string amounts),
codes/identifiers are strings, and business errors identify English fields.
The zero fixture has net 24.00, discount 1.00, total 24.00. The
[mixed fixture](fixtures/invoice-mixed.json) uses the documented 15% catalog
rate effective on 2025-02-07 and a zero-rated line: subtotal 34.00, two tax
groups, tax 1.50, total 35.50.

## Local proof and remaining gate

```sh
./gradlew test --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Tests use real disposable PostgreSQL, signed local OIDC fixture tokens, and
the actual invoice request and mapper with these two fixture files.
Until the official fiscal archives arrive, the real preview endpoint
returns 503 and real preparation reaches REVIEW_REQUIRED without reception.
A clearly test-only XML port substitute allows the successful HTTP preview
flow to be tested for deterministic unsigned bytes and zero writes/calls;
it cannot validate a signed artifact. A separate test-only preparation
boundary uses the actual mapper, actual scoped PKCS12 signer, and loopback
SOAP responder for the issuance/replay proof. Neither substitute is a
fiscal XSD or installed in production. The final merge requires original
XSDs, full unsigned/signed validation and the actual production preview and
issuance walkthrough.
