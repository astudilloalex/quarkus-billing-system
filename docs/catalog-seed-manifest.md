# Initial shared fiscal catalog manifest

The initial seed is V4. V19–V21 extend the dated catalog. Lookup keys are
(collection, parent tax code, code, issue date), not the upstream cache's
heuristic prefix. A row means the code mapping is documented by the listed
source; it is not a determination that the tax applies to a particular
taxpayer, party, or transaction. Null date bounds mean the cited table does
not state that boundary, not a fabricated historical start. A legal change
requires a new reviewed migration (retain prior rows and close their date
intervals). The application runtime has SELECT only. There is no tenant
catalog administration endpoint.

## Official sources

- [SRI electronic billing technical sheet 2.34, revision 2026-07-27](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/f8d9bb36-5632-4f96-b463-b9265b55338c/FICHA%20TE%CC%81CNICA%20COMPROBANTES%20ELECTRO%CC%81NICOS%20ESQUEMA%20OFFLINE%20Versio%CC%81n%202.34.pdf):
  section 5.7 Table 6, identification; 9.12–9.16 Tables 16–20, tax and
  withholding; Annex 4 Table 24, payment methods.
- [SRI ATS technical sheet, file 72d717c2-88ed-47b7-baba-50b87b7198b7](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/72d717c2-88ed-47b7-baba-50b87b7198b7/Ficha%20Tecnica%20Transaccional%20Simplificado%20ATS.pdf):
  Table 4 distinguishes document types from Table 5 support classifications.
  Its type table leaves start dates blank. Contextual support classifications
  and allowed document combinations require the withholding story.
- [SRI IVA page](https://www.sri.gob.ec/impuesto-al-valor-agregado-iva) and
  [Circular NAC-DGECCGC25-00000006, sections 1 and 2](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar?id=236482f4-6125-42fd-b073-62c99d08233d&nombre=NAC-DGECCGC25-00000006.pdf).
  Decree 198 establishes the 15% period from 2024-04-01 and decree 470
  continues it for 2025. Section 2 of the circular maintains 15% until
  changed by executive decree. V19 records that continuation from 2026-01-01.
  Reduced tourism rates have their own eligibility and decree dates.

## 2026 additions

- V20 loads 127 income concepts from the five ATS columns applicable in 2026. It folds identical contiguous periods and preserves the original rate expression and source column. Conditional concepts are discoverable even when issuance requires additional facts or a dedicated calculation. It also adds the country codes for each foreign-payment regime. [SRI ATS catalog](https://www.sri.gob.ec/o/sri-portlet-biblioteca-alfresco-internet/descargar/e6a826af-b22c-40bb-8752-d711f293b8f9/Catalogo_ATS.xls)
- V21 loads dated tariff subheadings from the three 2026 ISD schedules, including zero-rated entries. The schedules contain 1,067, 1,120 and 1,123 subheadings respectively. General 4580 and differentiated 4586 retain their Table 20 XML codes. Both migrations record the input workbook digest. [SRI ISD schedules and ministerial agreements](https://www.sri.gob.ec/impuesto-a-la-salida-de-divisas-isd)
- The issuance rules and fixtures identify which catalog entries can be used for a specific transaction. [ATS withholding profiles](withholding-certificates.md)

## Upstream inventory and decisions

Inventory: [pinned SQL](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/database/init.sql);
[pinned validator](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/catalogo-validator.service.ts).
All source rows are classified here; rejected/deferred entries are not
silently used for issuance.

| Upstream collection | Verified/corrected in V4 | Deferred or application data |
| --- | --- | --- |
| Tax rates (8 VAT entries; tax families 2, 3, 5) | 2/0 zero; 2/4 15% from April 2024, continued by V19; 2/5 starts 2024-04-01, not upstream January; 2/6 outside scope, 2/7 exempt (not percentages). | 2/2 and 2/3 historical applicability dates not resolved; 2/8 differentiated tourism need transaction-specific decree and days (not 0%); 2/10 officially recognized 13% code, no active general 13% period established for 2026. ICE and bottle-tax rates not present in upstream tax-rate seed and require their applicable rules. |
| Withholding (36 rows) | 6/4580 dated ISD rows in Table 20, including historical 2022 quarters and current 5% from 2024-04-01; added table code 4586 with its source start. VAT XML codes 2/1,2,3,9,10,11,7,8 per Table 20. | Upstream IVA 721,723,725,727,729,731 are not the electronic XML Table 20 codes; they are replaced by 1,2,3,9,10,11 respectively. V20 supersedes the upstream income rows using the five applicable ATS revisions. January 2023 ISD gap in Table 20 remains unfilled. |
| Payment methods (8 rows) | 01,15,16,17,18,19,20,21, dates from Table 24. | None; no assumed expiry. |
| Identification types (5 rows) | 04–08, Table 6; no dates stated. | Type-specific identification validation rules are S11, not inferred from reference regexes. |
| Supporting document types (23 rows) | 01–09,11,12,15,18,19,20,21,41,42,43,44,45,47,48 from ATS Table 4; code 20 description corrected to government administrative service. | No dates stated in table; this is not an ATS support classification or unrestricted permission to use every type in a particular transaction. |
| Transfer reasons (9 rows) | None asserted as official codes. | Application-specific labels 01–09 from pinned seed, flagged applicationData; callers may use as UI choices, fiscal validator excludes them. SRI technical sheet Table 15 treats motive as text. |

The upstream global catalog admin in
[controller](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/catalogos/catalogos-admin.controller.ts)
can mutate withholding rows. No tenant role in this migration can make that
change; migrations and fiscal review own shared catalog changes.
