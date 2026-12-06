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

Sources: [SRI current offline sheet 2.34, Annex 1 debit note](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf#page=59),
[pinned reference mapper](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/xml-builder.service.ts#L373-L456),
[official fiscal archive index](https://www.sri.gob.ec/facturacion-electronica).
The original byte-pinned NotaDebito_V1.0.0.xsd declares
infoNotaDebito/pagos with minOccurs=0; the enclosing motivos sequence is
unbounded, so multiple ordered motives are valid. The current 2.34 guide
printed page 59 designates pagos and the payment method/total as mandatory.
This is a real difference between the guide and the XSD. The original
issue contract does not supply payment data; the XSD-valid fixture therefore
does not invent a payment method. The current-guide payment requirement
needs an explicit API contract decision before regulatory release; XSD
validation alone does not prove live authorization.

```sh
./gradlew test --tests '*IssuanceWorkflowTest' --console=plain
./gradlew clean build --console=plain
```

Real PostgreSQL, local signed OIDC identity, actual mapper and scoped PKCS12
signer, unchanged original 1.0.0 XSD and loopback SOAP fixtures verify
independent issuance, replay, ordered exact reasons, single tax application,
full unsigned/signed validation and prequeue validation. No real SRI or
payment collection is performed.
