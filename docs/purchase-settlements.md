# Optional purchase settlement (type 03)

This is #32, not an upstream issuance route. The pinned reference
[enum](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/constants/sri.enums.ts)
declares 03, but its [controller](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/sri.controller.ts)
only issues the five core types.

## Official source and remaining gate

The [current SRI guide 2.34](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf),
July 2026, was inspected through its official PDF text on 2026-12-05.
Table 3 assigns code 03; Table 6 expressly excludes final-consumer
identification for this document; Annex 17, version 1.1.0 (printed pages
119–122), describes supplier/header, tax groups, payments, line details
and conditional reimbursement fields. This slice uses that source, not
the invoice schema.

Official archive as linked by the SRI index:
[XML y XSD Liquidación.zip](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/ee386507-04f8-4a45-b9cd-6d4e4c6ac1e6/XML%20y%20XSD%20Liquidaci%C3%B3n.zip).
Original archive bytes, member filename/hash, selected 1.1.0 XSD, official
sample and actual signature cardinality remain unavailable (timed out).
Do not assume the member filename or invent its hash. The production
registry selects 03/1.1.0 and fails closed until the real schema is pinned
and validated. The [synthetic fixture](fixtures/purchase-settlement.json)
and OpenAPI example prove the provisional local typed contract only;
the final worked fiscal request requires the original XSD checks.

## English command and local mapping

POST `/api/v1/purchase-settlements` uses the same verified writer/admin
tenant, required idempotency key, UUID issuer/site, issue date and 202
Location/status response as the five core routes. V17 adds the type to
the existing physical series/document checks without changing uniqueness.
The supplier, not a buyer, is the searchable counterparty. Typed
identification uses Table 6 (04/05/06/08); 07 is rejected.

| Accepted English path | XML path (under liquidacionCompra) |
| --- | --- |
| Server identity and issuer snapshot | infoTributaria (codDoc 03, real sequence/access key) |
| issueDate | infoLiquidacionCompra/fechaEmision |
| Stored establishment/issuer special/accounting fields | infoLiquidacionCompra/dirEstablecimiento, contribuyenteEspecial, obligadoContabilidad |
| supplier.identificationTypeCode / legalName / identificationNumber / address | infoLiquidacionCompra/tipoIdentificacionProveedor, razonSocialProveedor, identificacionProveedor, direccionProveedor |
| Calculated subtotal / discount | infoLiquidacionCompra/totalSinImpuestos, totalDescuento |
| Calculated tax groups | infoLiquidacionCompra/totalConImpuestos/totalImpuesto (codigo, codigoPorcentaje, baseImponible, tarifa, valor) |
| Calculated total / fixed currency | infoLiquidacionCompra/importeTotal, moneda |
| payments[].methodCode / amount / term / timeUnit | infoLiquidacionCompra/pagos/pago (formaPago, total, plazo, unidadTiempo) |
| lines[].productCode / auxiliaryCode / description | detalles/detalle (codigoPrincipal, codigoAuxiliar, descripcion) |
| lines[].quantity / unitPrice / discount / calculated net | detalles/detalle (cantidad, precioUnitario, descuento, precioTotalSinImpuesto) |
| lines[].attributes and taxes | detalles/detalle/detallesAdicionales and impuestos |
| additionalFields and supplier email/phone | infoAdicional/campoAdicional |

Unlike invoice header totals, the purchase header tax group includes
the percentage (tarifa). The source marks currency and payments
mandatory, including plazo; this first profile asks for an explicit
positive payment term and its unit rather than inventing a payment.
The supplier email is optional contact information, not a new recipient
override. Reimbursements, fiscal-machine-specific fields, tax-on-tax,
unsupported catalog classifications and optional unit-measure extensions
are not inferred; unknown input fields are rejected. The actual XSD
must confirm ordering, conditional rules and permitted field widths.

For the local vector: 2 × 25.50 − 1.00 = 50.00, VAT fixture code 4 at
15% = 7.50, total and payment 57.50. The supplier has a synthetic
national ID and an accented name. This is a dated local arithmetic
fixture, not a legal tax determination.

The document shares exact-number allocation, scoped signing identity,
durable single-send/reconciliation, artifact and RIDE jobs, query and
audit. Its RIDE title and party section distinguish LIQUIDACIÓN DE
COMPRA and Proveedor from an invoice. No production schema bypass exists.

## Local verification

```sh
./gradlew test --tests '*IssuanceWorkflowTest.*Purchase*' \
  --tests '*IssuanceWorkflowTest.purchaseSettlement*' --tests '*FiscalXmlAdapterTest'
./gradlew clean build
```

The synthetic boundary exercises actual HTTP, tenant/site, XML mapper,
local PKCS#12 signer, loopback SOAP authorization, retained wrapper and
PDF extraction, supplier query and foreign404. Missing supplier data,
final consumer, invalid tax, absent required payment term and unsupported
reimbursement fields are checked before numbering/enqueue. The production
preparation fails for missing official 03 schema. These checks do not
assert that the original official 1.1.0 XSD or live SRI accepted a file.
