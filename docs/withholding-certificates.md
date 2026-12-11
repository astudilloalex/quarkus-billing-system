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

## Choosing the date and base

| Family | Catalog date | Tax base |
| --- | --- | --- |
| VAT withholding (2) | Certificate issue date. The original source VAT rate uses the source issue date. | Portion of the VAT charged. The sum of VAT withholding bases cannot exceed the source VAT. |
| Income (1) | Earlier of `paymentDate` and `creditDate`. Supply at least one. | Income subject to withholding. The sum of income bases cannot exceed the source subtotal. |
| ISD (6) | Transfer date in `paymentDate`. | Gross outflow less the exempt amount, as assessed for that transfer. Total gross transfers cannot exceed the source payment. |

The income or ISD event must fall in the declared `fiscalPeriod`. A source can have multiple tax families. The common decimal calculation checks each submitted percentage and rounds each retained amount to cents using HALF_UP. A missing period, rate mismatch or unsupported rule returns HTTP 422 before numbering.

### Income

The March example retains 3.00 on income of 100.00 (307) and 4.50 on VAT of 15.00. For a credit on February 28 followed by a March payment, 307 uses the February rate of 2%. [Income and VAT request](fixtures/withholding-income.json)

For ordinary domestic payments configure the issuer's withholding-agent designation or special taxpayer number. Report the recipient as `INDIVIDUAL`, `ENTITY` or `TRUST` when the concept requires it. The implemented statutory cases include purchase settlements, distributions of dividends, disposals of equity rights, certified banana purchases and payments abroad. The caller selects the fiscal concept and declares the taxable portion. The API checks the dated rate and profile against those facts.

- For conditional transport from August 1, 310 distinguishes a customer paying for the operator's vehicle (1%) or a member's vehicle (0%). For 332E the operator pays the member (1%). The operator/member scenarios apply to commercial land transport other than taxis. The transitional member-invoicing arrangement uses 1% for the customer payment and 0% for the operator payment through December 31.
- Dividend support 10 uses source 19. Provide the payment date, corporate income tax and profit year. Domestic concepts 326 and 327 require the ownership-disclosure indicator. The reported taxable base already reflects the applicable exempt amount.
- For 338 the certified-production profile requires the certificate reference and validity stated on the separate purchase invoice, boxes, unit price and applicable minimum price. The base uses the greater price per box. Uncertified weekly purchases and the export settlement 340 require other calculations.
- With payment location 02, provide the regime and its catalog country, preferential-jurisdiction flag and treaty indicator. For domestic-law treatment state whether the payment is taxable. The China treaty profile covers dividends (504), interest (505) and royalties (509/509A), subject to the dated ATS options. It requires the beneficial-owner declaration, residence certificate reference and whether ISD applies. Other treaties, taxpayer-specific self-withholdings (including 3481) and rates without an implemented calculation are rejected.

The domestic agent rules come from article 92 of the implementing regulation. Transport, certified banana purchases and China treaty rates use their own published rules. [Regulation, article 92](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/0e2519d4-b293-4e84-9f37-941440d42bf2/REGLAMENTO%2520PARA%2520LA%2520APLICACI%25C3%2593N%2520DE%2520LA%2520LEY%2520DE%2520R%25C3%2589GIMEN%2520TRIBUTARIO%2520INTERNO.pdf#page=112) · [Transport resolution](https://esacc.corteconstitucional.gob.ec/storage/api/v1/10_DWL_FL/eyJjYXJwZXRhIjoicm8iLCJ1dWlkIjoiMWQ5YzljMWQtY2UyZC00Yzk0LWE3ZGEtNTA0MGZlZDA0NThkLnBkZiJ9#page=3) · [Banana resolution](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/2b9171ba-8985-407b-8587-2cc25a03039f/NAC-DGERCGC20-00000082.pdf) · [Ecuador–China agreement and protocol](https://www.asambleanacional.gob.ec/es/system/files/solicitud_del_pr_para_que_la_an_apruebe_el_acuerdo_entre_la_republica_del_ecuador_y_la_republica_popular_china_para_evitar_la_doble_imposicion_y_prevenir_la_evasion_fiscal_con_respecto_a_los_impuestos_sobre_la_renta_12.pdf#page=21)

### ISD

Configure `isdWithholdingAgent: true` on a legally authorized issuer through the issuer configuration API. Existing issuers default to false. The withheld party is the taxpayer ordering the transfer. The transaction reference and exempt amount come from the settlement. [ISD request](fixtures/withholding-isd.json)

- General taxable transfers use `GENERAL_TRANSFER` and 4580. On a gross transfer of 1,000 with a documented exemption of 100, the 5% withholding is 45.00.
- Productive imports use `PRODUCTIVE_IMPORT` and 4586. Provide the ten-digit tariff subheading as a string. A listed 2.5% import on a taxable base of 1,000 produces 25.00. The three published lists cover February–May, June–July and August–December 2026. The February list supplies the first supported date for differentiated imports. A missing subheading or a listed 0% rate cannot produce a 4586 line.

### Source documents

Ordinary supports 01, 02, 03, 04, 06 and 07 accept invoices or purchase settlements. The supported foreign source 15 accepts supports 02, 04 and 07. Support 14 covers member invoices to transport operators. Source issue dates, optional accounting dates and authorization numbers retain their ATS formats. Payment method and source VAT groups are checked against the source date. Foreign identification 08 requires subject type 01 (individual) or 02 (entity), independently of the payment location.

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
