# Debit notes

Submit `POST /api/v1/debit-notes` with the
[complete zero-rate fixture](fixtures/debit-note-zero.json) or
[taxable fixture](fixtures/debit-note-taxable.json), using a scoped writer
or admin OIDC identity, actual local issuer/point UUIDs, and
`Idempotency-Key`. The common acceptance, replay, bounded wait and
English problem contract apply. An external invoice reference (01) does not
require a local invoice row or modify its lifecycle. The debit note has its
own type 05 access key and counter.

Use the source invoice issue date for VAT; the original number is a fixed
NNN-NNN-NNNNNNNNN string. Each ordered reason has a nonblank description
(up to 300 characters) and positive exact monetary amount. The shared
VAT-only initial profile validates a single tax classification against the
aggregate reason base and applies it exactly once. The zero fixture has
two reasons 10.10 and 2.20, subtotal/total 12.30; the original issue date
in the taxable fixture selects the cataloged 15% rate, so rounded VAT is
1.85 and total is 14.15.

Mapping: `notaDebito` 1.0.0, standard tax header, `infoNotaDebito` with
the English buyer/reference fields, `totalSinImpuestos`, nested
`impuestos/impuesto`, `valorTotal`, then `motivos/motivo` with `razon`
and `valor` in the original order. Buyer contacts and optional named fields
go in the shared `infoAdicional`. There is no fabricated payment method,
charge collection, or mutation of the supporting invoice.

Sources: [SRI earlier offline sheet 2.32, Annex 1 debit note](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/29562323-2e76-42f5-abb6-cb7ac542c3c6/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.32.pdf#page=58),
[pinned reference mapper](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/xml-builder.service.ts#L373-L456),
[official fiscal archive index](https://www.sri.gob.ec/facturacion-electronica).
The earlier sheet illustrates a payments block but the pinned reference and
this story's contract do not supply debit-note payment data. The original
1.0.0 schema/current guide must resolve this discrepancy before integration;
do not invent a payment allocation or claim schema acceptance from this
provisional mapper.

```sh
./gradlew test --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Real PostgreSQL, local signed OIDC identity, actual mapper/scoped PKCS12
signer and loopback SOAP fixtures verify independent issuance, replay,
ordered exact reasons, one application of tax, and prequeue validation.
The test-only mapper/validation boundary is not an official XSD.
Original fiscal bytes and current-contract validation remain merge gates.
