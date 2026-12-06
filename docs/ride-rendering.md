# Authorized printed representations (RIDE)

The RIDE job consumes the immutable fiscal snapshot, the exact retained signed
receipt and the retained authorization element. It does not read the current
issuer profile, calculate tax amounts, or call SRI. The authorization must be
`AUTORIZADO`, match the document number, access key, original offset/date and
environment, and contain the same fiscal XML tree as the retained signed
receipt. Serialization-only whitespace and the signature envelope are not
part of that comparison. The signing and XML validation stories own the
cryptographic and schema-validation checks; the presentation layer does not
claim to perform them again.

## Renderer and local assets

* Java 25; Quarkus Qute `io.quarkus:quarkus-qute` from the 3.40.1.2 BOM;
  checked template `templates/ride/document.html`.
* `com.github.librepdf:openpdf-html:3.0.5` (OpenPDF core 3.0.5).
  The [HTML module](https://github.com/LibrePDF/OpenPDF/tree/3.0.5/openpdf-html)
  uses the OpenPDF renderer in the same JVM. No Carbone, LibreOffice, browser
  service or remote render endpoint is needed.
* `com.google.zxing:core:3.5.4` renders a Code 128 PNG locally.
  `org.apache.pdfbox:pdfbox:3.0.6` is test-only and reads the generated PDFs.
* Liberation Sans Regular and Bold from Debian `fonts-liberation`
  `1:2.1.5-3`, SIL Open Font License 1.1. The full notices are in
  `src/main/resources/ride/fonts/LICENSE.txt`. SHA-256:
  * Regular: `bade59d822652f76e6941aa87b40a87c13d1cc70db98ededb5011127efafd1d3`
  * Bold: `1b5f2da6f4cadce4c05b9ecebe3a6fcd374eb95ae443605e799f4c3287978939`

No client-provided markup is interpolated as HTML. The checked Qute HTML
template escapes strings; the only resource URI is the generated access-key
image. The renderer accepts only the pinned library's packaged default CSS and
the generated symbol; it rejects other resource locations and reads
embedded TrueType fonts from the classpath. Both fonts are registered as embedded
Unicode fonts directly from their packaged bytes. HTML assembly, XML evidence
checks, barcode generation and PDF layout execute on a worker thread. No
database transaction surrounds that work.

## Fiscal source and limitations

The [official SRI electronic invoicing page](https://www.sri.gob.ec/facturacion-electronica)
lists the current [technical guide 2.34 (July 2026)](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf).
The official original 142-page PDF, SHA-256
`7333aebfbdf2cb3ba83f9fc67a7a7f0346ca59506480a260cc42f96dbdfc13c9`,
was retrieved and verified 2026-12-05.
Section 9.19 describes the Annex 2 printed models (pages 60–65);
sections 9.20–9.21 and Annex 2 state that the barcode is optional and
give GS1-128 placement guidance. Our local symbol is an ordinary
Code 128 encoding of the exact 49-digit access key, with the key also
printed as text; no unverified GS1 application identifier/FNC1 contract
is asserted. Annex 26, page 135, requires the applicable third-party
provider RUC in additional information and shows it in the RIDE. We
print the exact `RUC Proveedor` value retained in the authorization
wrapper, not the current configuration. Original fiscal XSD/archive and
PDF guide hashes are pinned in `docs/sri-xml-contracts.md`. Local renderer
tests consume actual XSD-validated, signed synthetic authorizations.

The document names (FACTURA, NOTA DE CRÉDITO, NOTA DE DÉBITO, COMPROBANTE DE
RETENCIÓN, GUÍA DE REMISIÓN), original SRI authorization metadata, and fiscal
terms such as RUC, clave de acceso and ambiente are retained. Explanatory
labels and implementation names are English. Each document has its own
typed sections: invoice lines/payments/totals, credit reference and reason,
debit charges, per-source ATS withholding records, or dispatch transport
and destination quantities without fabricated prices. Unlike the
[pinned reference HTML](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/templates/ride.html),
this template is repository-owned, has paginating detail tables and a
generated symbol instead of an image placeholder. Names, access keys, fiscal
values, and leading-zero codes come from retained evidence.

## Persistence and retrieval

Migration V14 registers `RIDE_RENDER`. Authorization stores the wrapper,
transition and render job in the same transaction. Render retries are
separate from reception and lookup. The worker checks the tenant-scoped
`RIDE_PDF` before layout and checks the claim token and artifact again while
committing the first completed PDF. A retry after a successful artifact
commit reuses that exact byte sequence even if a previous worker died before
finalizing its job. Bad authorization evidence is a permanent local render
failure; other renderer failures retry under the shared bounded job policy.
Neither changes the authorized document or its XML artifacts.

`GET /api/v1/documents/{id}/artifacts/ride-pdf` returns 404 until the PDF
exists, then 200 with `application/pdf`. Repeated reads return the retained
bytes (not a rerender). The same tenant authorization applies to XML
downloads.

## Local verification

Use the disposable PostgreSQL setup and Java 25 described in the README.
The targeted test uses real typed mappers and the real local PKCS#12 signer,
a local SOAP stub, and the actual original fiscal XSD validation before
and after signing. It proves the original schema acceptance and local
rendering, not live SRI authorization.

```sh
./gradlew test --tests '*IssuanceWorkflowTest.*Ride*' \
  --tests '*IssuanceWorkflowTest.*ride*' \
  --tests '*IssuanceWorkflowTest.longInvoice*'
./gradlew clean build
```

The tests cover the five fixture types with PDF text extraction, barcode
decoding from a rendered page, a 90-line accented invoice, historical profile
changes, escaped text, retry, competing completions, lease recovery, exact
PDF downloads and conflicting authorization evidence.
