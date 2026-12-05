# SRI XML contract provenance

## Official registry

The source of truth for the five baseline document schemas is the [SRI
electronic billing index](https://www.sri.gob.ec/facturacion-electronica). It
lists the XML/XSD package releases from February 2022. The separate offline
technical sheet is version 2.34 (updated July 2026); that is not an XML document
version.

| Type | Root | Selected XML version | Official archive (February 2022) |
| --- | --- | --- | --- |
| 01 | `factura` | 1.1.0 | [XML y XSD Factura.zip](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/05546998-6f29-4870-be3b-62650f312a6c/XML%20y%20XSD%20Factura.zip) |
| 04 | `notaCredito` | 1.1.0 | [XML y XSD Nota de Crédito.zip](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/dfc944cd-5f18-4433-a626-3cc64cfc4549/XML%20y%20XSD%20Nota%20de%20Cr%C3%A9dito.zip) |
| 05 | `notaDebito` | 1.0.0 | [XML y XSD Nota de Débito.zip](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/ccc3913a-879e-41b6-82b7-11b627b7d1d8/XML%20y%20XSD%20Nota%20de%20D%C3%A9bito.zip) |
| 06 | `guiaRemision` | 1.1.0 | [XML y XSD Guía de Remisión.zip](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/642ba34d-82d0-49d8-9622-5946f8eda268/XML%20y%20XSD%20Gu%C3%ADa%20de%20Remisi%C3%B3n.zip) |
| 07 | `comprobanteRetencion` | 2.0.0 | [XML y XSD Comprobante de Retención.zip](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/90950fca-73a7-4cfb-9c2d-3142b10435f2/XML%20y%20XSD%20Comprobante%20de%20Retenci%C3%B3n.zip) |

The later purchase-settlement extension #32 uses the separate [XML y XSD
Liquidación.zip](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/ee386507-04f8-4a45-b9cd-6d4e4c6ac1e6/XML%20y%20XSD%20Liquidaci%C3%B3n.zip)
release, not an invoice schema. The authoritative XML signature schema is
[W3C XML Signature core schema](https://www.w3.org/TR/xmldsig-core/xmldsig-core-schema.xsd).
The original schema declares an external XML Schema DTD, which itself
references the datatypes DTD. All three original W3C resources are pinned
locally without editing their declarations or constraints.

| Original W3C resource (retrieved 2026-12-05) | SHA-256 |
| --- | --- |
| [xmldsig-core-schema.xsd](https://www.w3.org/TR/xmldsig-core/xmldsig-core-schema.xsd) | `d102ad3df7664c307e0c2c776ba4a90513b1969974d8a940bae1a77f9f21e15d` |
| [XMLSchema.dtd](https://www.w3.org/2001/XMLSchema.dtd) | `2032ead9fd47a61b22fe56aa02be1840bd9bb9015b0c0d3f1e8aac75dd91c3b9` |
| [datatypes.dtd](https://www.w3.org/2001/datatypes.dtd) | `6946432ca7af2e9584f91b48564111fd2c73c8debbbcd9a0e3f5ddd382eeb51c` |

The published signature XSD retains its declared HTTP DTD system ID; the
resolver returns only the pinned local bytes for that ID and the relative
datatypes dependency. Runtime document DTDs remain disabled.

**Fiscal retrieval/verification remains incomplete.** On 2026-12-05 all six
official fiscal ZIP GETs (including the optional purchase-settlement archive)
timed out with zero bytes (curl exit 28), both before and after a retry with
longer deadlines. The official invoice alternate query-style URL and current
technical-sheet retrieval also timed out. The current official guide is now readable through its published PDF text and page image; original transferable PDF bytes/hash remain unavailable. The three original W3C resources
above were subsequently retrieved successfully and their exact bytes and
hashes are pinned. We do not yet have the original SRI archive bytes, member
names, fiscal schema signature cardinality, example bytes or retrieval
hashes. No replacement fiscal schema is supplied. Runtime fiscal validation
fails closed with `CONTRACT_UNAVAILABLE` until the selected official root
schema is pinned.

## Pinning procedure (required before merging this story)

1. Obtain the original archive bytes from the official URLs above. Verify
   archive integrity with `unzip -t`. Record the retrieval date, archive
   filename, release, URL, and SHA-256 for each archive and each exact selected
   XSD and XML sample member. Inspect imported paths and signature cardinality
   from the original XSD, including default occurrence constraints.
2. Retain the byte-exact XSDs and official examples. Store schemas under a
   stable classpath path under `src/main/resources/sri/` and examples under
   test resources. Record the original member names separately if the resource
   path is normalized. Pin the W3C import and any needed original dependency
   bytes; do not edit the published constraints or strip required elements.
3. Populate `src/main/resources/sri/schema-pins.properties`. For a type
   code/version, set `schema.<code>.<version>.resource` (classpath path),
   `schema.<code>.<version>.sha256` (lowercase hex SHA-256), and
   `schema.<code>.<version>.signature-required` (true/false as read from
   the schema). List explicit import IDs in `imports`, then for each
   `import.<id>.` set `namespace`, `system-id` (the declared reference),
   `resource`, and `sha256`; `type` defaults to the XML Schema namespace.
   The registry does not permit arbitrary locations or network fallback.
4. Verify the exact reserved field spelling and applicability against the
   official technical sheet's Annex 26 (the exact name is now confirmed). Set `provider-field` in that same
   pinned index only after verifying the source.
5. Add the official examples to the offline test suite and validate the original
   bytes against the five complete schemas. If a signature is mandatory,
   initial unsigned preparation returns `DEFERRED_TO_SIGNATURE` and the
   complete signed fiscal document must be validated before transmission.
   Do not claim an unsigned example satisfied a schema requiring a signature.

## Adapter decisions and comparison

Compare against the [pinned XML builder](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/xml-builder.service.ts)
and [version definitions](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/constants/sri-endpoints.constant.ts).
The Java adapter writes ordered, escaped UTF-8 XML via StAX; the type-specific
mappers will be supplied by the five issuing stories. The common
`infoTributaria` is taken from the accepted issuer snapshot and generated
access key. Decimal helpers use an explicit exact scale and plain notation;
rounding must already have been performed by the fiscal calculation.
The existing issuer RIMPE boolean represents the standard
`CONTRIBUYENTE RÉGIMEN RIMPE` legend (SRI technical sheet 2.25, Annex 22);
it does not infer the distinct Negocio Popular classification.

The [SRI provider notice under resolution NAC-DGERCGC26-00000027](https://www.sri.gob.ec/detalle-noticias?idnoticia=1318&marquesina=1)
requires third-party billing users to include the provider RUC in additional
information. The [official sheet 2.34](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf),
updated July 2026, Annex 26 (printed page 135), was inspected through the
official PDF text and example page on 2026-12-05. It specifies the exact
name attribute `RUC Proveedor` on the lowercase `campoAdicional` in
`infoAdicional`, with the provider's RUC as text. The example also shows
the value on the RIDE. That exact spelling is now the classpath pin;
the legacy `RUCProveedorSistema` is a reserved alias, not emitted.
The value comes only from `BILLING_SRI_PROVIDER_RUC`. The policy rejects
conflicting/untrusted fields and deduplicates matching aliases.
`BILLING_SRI_PROVIDER_RUC_REQUIRED=true` is required for third-party
deployments subject to the requirement. No default RUC is invented.
The original PDF bytes/hash and fiscal archive bytes remain outstanding;
this confirms the source wording, not an actual XSD result.


Validation is offloaded through Quarkus' Vert.x worker boundary, outside the
caller's database transaction. The hardened parser refuses document DTDs and
external entities, checks root/type/version/id, and validates against a
compiled, content-hashed schema with explicit local-only dependency pins.
Diagnostics retain a bounded validation code and location, not fiscal text.

## Current local checks (partial acceptance)

```sh
./gradlew test --tests '*FiscalXmlAdapterTest' --console=plain
```

These tests exercise all five serializer roots and representative ordered
bodies, escaped text, date/decimal formatting, provider policy, missing and
altered pins, required-child and version/type rejection, signature-stage
selection, a synthetic local import, and zero external fetches. A separate test compiles the original W3C XML
Signature schema through its pinned DTD dependency chain, then demonstrates
that an empty signature fails the original schema constraints. The synthetic
schemas are **only test mechanics**; they do not represent any SRI or W3C
contract. Annex 26 source spelling is verified from the official guide text/example; original PDF/ZIP bytes, hashes and fiscal example validation remain explicit acceptance gates.
