# SRI XML contract provenance

## Official registry

The source of truth for the five baseline document schemas and the optional type 03 is the [SRI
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

The purchase-settlement extension #32 uses the separate [XML y XSD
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

## Byte-exact official source pins

The original ZIPs and current guide were retrieved from the **actual links on
the official index** on 2026-12-05 (America/Guayaquil; 2026-12-06 UTC).
All ZIPs passed integrity checks. Earlier direct HTTP GETs timed out; the
official browser link recovery supplied the original archive bytes. SHA-256
values are recorded in the [source manifest](../src/test/resources/sri/official-source-manifest.properties).
The untouched archive bytes are test resources and their exact selected XSD
members are runtime resources. Tests compare the archive/member SHA-256 and
byte-for-byte classpath copy; original line endings are preserved.

| Type | Selected schema member (basename) | Archive SHA-256 | XSD SHA-256 |
| --- | --- | --- | --- |
| 01 | factura_V1.1.0.xsd | `ba1ff0c4e329fe759c3f88dc75f2975780b315b6eb3d0069071b77c1f26fec03` | `62db9bf0ecceb00ef2b7ed136e59224815e5e5e33c77efc6a0552001e052eb8b` |
| 03 | LiquidacionCompra_V1.1.0.xsd | `4ecd62bb9be31469a4fa80d16b891ed8e1ee1afd8b4f9a799e3818e9d96dc329` | `58c9cd96edf93d92ef6692cd028e689080257c9ba2941fe04fe1d426ebc4b5b6` |
| 04 | NotaCredito_V1.1.0.xsd | `9b7e9c1a240ae39a858aa8fbaf91c41c761417e7bd763ccb20ffc0b81ad1bd43` | `379e9f270d71ab4578f130a736c9abe5eb1d7969375ecdef55d2973583ec5ab0` |
| 05 | NotaDebito_V1.0.0.xsd | `068a70165bf76974fb64ea435d66d927863569083b1a5ce5d017b4f50d21ab14` | `f40323adef667a2d95de75a611272a78b73a7f82711201bd7a7a52d3bb353fd6` |
| 06 | GuiaRemision_V1.1.0.xsd | `2830d06822b7110f0dd29364320071f5389b8c4471b2c842fe965e38d6c59ba2` | `4777fd94b5f7b108da3db0dd3d2c71d1539ced221cba246ebeaa40fb17f3dee1` |
| 07 | ComprobanteRetencion_V2.0.0.xsd | `d365dec7ffe15199ddb1eefa8b91c12e4bdc884cbc40b4177410466148c255f8` | `1e006d6d16c791c8f5b23d1f3e006cd066ccba2bfb797a3cb9098bd09c793cb7` |

The official [2.34 July 2026 technical guide](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf)
contains 142 pages; original PDF SHA-256
`7333aebfbdf2cb3ba83f9fc67a7a7f0346ca59506480a260cc42f96dbdfc13c9`.
Annex 26 printed page 135 is the source of the exact provider field. The
source manifest records the official sample's original member path and hash.
The publisher's accompanying XML members are **generator templates**, with
attribute `version="version0"` and workstation `xsi:noNamespaceSchemaLocation`
hints. They are preserved in the original ZIPs and deliberately rejected as
issuance documents. The verified synthetic complete wire fixtures are
separate; their expected results are validated without changing the official XSD.

All six selected XSDs import the relative `xmldsig-core-schema.xsd` and
declare a single enveloped Signature with `minOccurs="0"` (default
`maxOccurs="1"`). Thus the unsigned document receives **FULL_SCHEMA**
validation; a signed document must also receive full validation and contain
exactly one direct signature. Optional in the schema does not mean an unsigned
document is eligible for fiscal transmission. The signature adapter and worker
enforce signing and the subsequent complete validation. The actual schemas
require issuer RUC to match `[0-9]{10}001`; this is an XSD field constraint,
not an inferred RUC checksum or a substitute for official identification.

The optional type-03 1.1.0 original archive/member/example are pinned and
enrolled in the same production registry without changing their bytes.
Missing/altered schema bytes or unlisted dependencies still fail closed.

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
The original PDF byte hash and the archived schema/fixture checks are recorded
above. The provider field is independently checked by the serializer and XSD.


Validation is offloaded through Quarkus' Vert.x worker boundary, outside the
caller's database transaction. The hardened parser refuses document DTDs and
external entities, checks root/type/version/id, and validates against a
compiled, content-hashed schema with explicit local-only dependency pins.
Diagnostics retain a bounded validation code and location, not fiscal text.

## Offline acceptance checks

```sh
./gradlew test --tests '*FiscalXmlAdapterTest' --console=plain
```

These tests exercise all five serializer roots and representative ordered
bodies, escaped text, date/decimal formatting, provider policy, missing and
altered pins, required-child and version/type rejection, signature-stage
selection, a synthetic local import, and zero external fetches. A separate test compiles the original W3C XML
Signature schema through its pinned DTD dependency chain, then demonstrates
that an empty signature fails the original schema constraints. The synthetic schemas in the mechanics tests remain distinct from the six
official packages. The official-archive test compares exact ZIP/member
hashes, verifies the original template distinction, then validates one
complete synthetic sample and a reserialized wire tree per selected type.
Missing required RUC and wrong version are rejected. The exact provider
field and escaped UTF-8 are tested within the original schema constraints.
