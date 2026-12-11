# Migration parity and scope

Baseline: [upstream b41a7c79ba3fb2f0977efd3065bc126e1d9651ac](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/tree/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac).
The route inventory below is taken from the pinned controller decorators
and corresponding services, not just its README. Legacy paths are shown
relative to their controller prefix; new business operations are under
`/api/v1`. **Implemented** means an implemented/local-tested migration
slice, not that current fiscal regulatory validation or integration has
been approved. #13's original baseline archives and current guide are byte-pinned.

| Upstream controller/service (pinned) | Observed behavior | English operation or replacement | Difference / scope status | Reproducible fixture |
| --- | --- | --- | --- | --- |
| [sri.controller.ts][sri] POST sri/emitir/factura; [sri.service.ts][service] | Spanish DTO with issuer RUC, generates/signs/sends invoice, configured sync or queue | POST invoices | Implemented; typed stored issuer/site, 202 + idempotency; optional bounded wait; no supplied key | invoice-mixed.json, invoice-zero.json; IssuanceWorkflowTest |
| [sri.controller.ts][sri] POST sri/emitir/nota-credito | Credit adjustment DTO and issue service | POST credit-notes | Implemented; validated external invoice reference; separate sequence | credit-note-zero.json, credit-note-taxable.json |
| [sri.controller.ts][sri] POST sri/emitir/nota-debito | Debit reasons and tax totals | POST debit-notes | Implemented; ordered reasons; original 1.0.0 XSD permits absent payments; current 2.34 guide discrepancy documented | debit-note-zero.json, debit-note-taxable.json |
| [sri.controller.ts][sri] POST sri/emitir/retencion | Withheld party and support/tax data, issuance service | POST withholding-certificates | Implemented; typed nested ATS source groups, bounded supported fiscal profiles | withholding-domestic.json, withholding-foreign-id.json |
| [sri.controller.ts][sri] POST sri/emitir/guia-remision | Carrier, destinations and details | POST dispatch-guides | Implemented; distinct recipient goods, no invented money | dispatch-guide.json, dispatch-guide-no-reference.json |
| [sri.controller.ts][sri] POST sri/preview/factura | Unsigned preview returned in JSON wrapper | POST invoices/preview | Changed; XML media type; TEST/numeric code 00000000; no number, credential, storage or SOAP | invoicePreviewIsDeterministicReadOnlyAndRequiresNoCredential |
| [sri.controller.ts][sri] POST sri/validar | Multipart arbitrary signed XML structure validation | Internal offline XML adapter and local schema tests | Outside public core; no arbitrary file-validation API | FiscalXmlAdapter tests and XML pins |
| [sri.controller.ts][sri] POST sri/debug/factura-firmada | Non-production superadmin signed debugging output | Internal local signer and test fixtures | Outside core HTTP; no credential/debug XML endpoint | XAdES tests with actual PKCS12 |
| [sri.controller.ts][sri] GET sri/autorizar/:claveAcceso, GET sri/verificar/:claveAcceso | Direct SRI authorization query and read-only external verification | GET documents/{id}; POST documents/{id}/reconcile | Changed; GET is local; reconcile only scoped persisted uncertain/received docs | IssuanceWorkflowTest lookup, ambiguity, review |
| [sri.controller.ts][sri] POST sri/sincronizar; POST sri/comprobantes/:claveAcceso/reintentar | Bulk synchronization, optional resubmission, retry returned/rejected receipts | Durable per-document lookup/reconcile; POST documents/{id}/retry-issuance for unmarked failed issuance only | Changed; explicit keyed POST documents/{id}/resubmit uses the original signed artifact after a fresh empty lookup; bulk resubmission deferred | Controlled process-loss/61s lease, exhaustion, manual retry and poll tests |
| [sri.controller.ts][sri] GET sri/comprobantes | Filtered paged list; legacy RUC access checks | GET documents | Changed; tenant predicate, exact filters, stable composite cursor, local only | DocumentQueryResourceTest |
| [sri.controller.ts][sri] GET sri/comprobantes/:claveAcceso | Detail by access key | GET documents/{id}; list accessKey filter | Changed; UUID scoped to tenant, original messages plus review reason | DocumentQueryResourceTest |
| [sri.controller.ts][sri] GET sri/comprobantes/:claveAcceso/xml; [xml-storage.service.ts][storage] | Retrieve authorized XML from file storage | GET documents/{id}/artifacts/signed-xml or authorized-xml | Changed; immutable DB bytes, separate original signed receipt and wrapper | Artifact/issuance tests |
| [sri.controller.ts][sri] GET sri/comprobantes/:claveAcceso/ride; [ride.service.ts][ride] | Generate RIDE via reference HTML/renderer | GET documents/{id}/artifacts/ride-pdf | Changed; retained typed local Qute/OpenPDF rendering job; no external renderer | Five PDF text fixtures, barcode decode, retry |
| [sri.controller.ts][sri] PATCH sri/comprobantes/:claveAcceso/anular | Mark non-authorized record annulled | POST documents/{id}/cancel | Changed; only never-claimed local document; preserves identity/history | Claim/cancel race tests |
| [sri.controller.ts][sri] POST sri/comprobantes/:claveAcceso/solicitud-anulacion; POST sri/anulaciones/:solicitudId/responder; GET sri/anulaciones/:solicitudId | Receiver acceptance/rejection workflow and request state | None | Explicitly outside core; separate official fiscal workflow, not local cancellation | No route; cancellation state guards |
| [sri.controller.ts][sri] POST sri/comprobantes/anulacion-masiva | Superadmin bulk annulment | None | Outside core; no global/bulk fiscal revocation | No route |
| [emisores.controller.ts][issuers] GET/POST emisores, GET/PUT/DELETE emisores/:id | Issuer configuration by tenant/RUC | GET/POST issuers, GET/PATCH issuers/{id} | Changed; soft status transition and immutable RUC/tenant | IssuerResourceTest |
| [puntos-emision.controller.ts][locations] emisores/puntos-emision/:emisorId[/:puntoEmisionId] | Combined creation/lookup/modify/deactivate of emission points | issuers/{id}/establishments; establishments/{id}/emission-points | Changed; explicit parent records, fixed codes, active ancestry | LocationResourceTest |
| [secuenciales.controller.ts][sequences] GET emisores/secuenciales/:emisorId[/:puntoEmisionId], PATCH .../:tipoComprobante | Inspect/adjust sequences | GET/PUT emission-points/{id}/sequences/{documentType} | Changed; monotonic scoped cutover, locked physical/environment series, no allocation on GET | SequenceResourceTest |
| [certificate.controller.ts][certificates] GET certificates/list-certs, POST upload-cert, GET cert-info/:fileName, POST validate-cert/:fileName, DELETE delete-cert/:fileName | Filename-based PKCS12 management and validation | GET/POST issuers/{id}/certificates; GET/DELETE certificate version | Changed; tenant/issuer UUID version, AES-GCM, signing-time JDK check, never downloads keys | CertificateResourceTest |
| [catalogos.controller.ts][catalogs] GET catalogos/impuestos, retenciones, formas-pago, tipos-identificacion, documentos-sustento, motivos-traslado | Fiscal code lists | GET catalogs/{catalog}?effectiveOn=... | Changed; dated sourced read-only catalog with unsupported rates rejected | CatalogResourceTest, seed manifest |
| [catalogos-admin.controller.ts][catalogadmin] GET/POST/PATCH/DELETE catalogos/admin/retenciones | Mutable withholding catalog administration | Reviewed Flyway migrations | Outside tenant HTTP core; immutable shared regulatory sources | Catalog manifest and grants |
| [auth.controller.ts][auth] POST auth/login, refresh, register; GET auth/me; PATCH change-password | Local auth/user administration | OIDC Bearer validation; provider-managed users/passwords | Changed; no local password or superadmin login API | OidcAccessTest |
| [tenants.controller.ts][tenants] GET/POST/PUT/DELETE tenants | Superadmin cross-tenant CRUD | Operator tenant provisioning + verified tenant_id claim | Changed; no cross-tenant business admin API | seed-local-tenant.sql, isolation tests |
| [webhooks.controller.ts][webhooks] GET eventos, GET/POST webhooks, GET/PUT/DELETE :id, POST :id/regenerar-secreto, GET :id/logs; [webhook.processor.ts][processor] | Event list, signed deliveries, rotation and logs | webhooks CRUD/PATCH, rotate-secret, deliveries; OpenAPI event enum | Implemented with persisted event bytes and durable at-least-once retry, exact allowlist; no remote body | WebhookWorkflowTest |
| [status.controller.ts][status] GET status and GET root; [audit.service.ts][audit] | Service status and audit capture | /q/health/live, /q/health/ready, /q/metrics on management listener; GET audit-events | Changed; runtime DB readiness, bounded metric labels, commit-only audit | AuditWorkflowTest and timeout metric test |
| [template.controller.ts][templates] GET templates, POST templates/upload, GET download/:id, DELETE :id | User-managed templates | Repository-owned fiscal Qute template | Generic template management outside core | RIDE template and tests |
| [image.controller.ts][images] POST images/upload, GET images/list, DELETE :fileName | Generic image management | Packaged fonts and locally generated barcode | Outside core; no arbitrary asset service | RIDE tests |
| [pdf.controller.ts][pdf] POST generate-pdf/download/:templateId, save/:templateId, with-images/download/:templateId, with-images/save/:templateId; GET list/:type, POST upload/:type, DELETE :type/:fileName | Generic PDF generation, images, uploads/files | RIDE only | Generic documents, PDF signing/uploads outside fiscal core | RIDE fixture only |
| [document.controller.ts][documents] GET documents/formats, POST download/:templateId, save/:templateId | Generic template-driven output in multiple formats | Fiscal document query and artifact API only | Outside core generic rendering | Query/RIDE tests |
| [realtime.controller.ts][realtime] SSE realtime/events; [realtime.service.ts][realtime-service] | Real-time broadcast with legacy token handling | GET /api/v1/events | Optional #34, bearer header; tenant-scoped durable cursor, no token query, live/replay, idle comments and JWT expiry | EventStreamResourceTest, event-stream.md |
| [sri.enums.ts][enum] type 03 enum; no corresponding upstream issuance decorator | Purchase settlement type declaration only | POST purchase-settlements | Optional #32 implemented, Annex 17 and exact original 1.1.0 XSD verified | purchase-settlement.json; local supplier XML/PDF test |
| [common.dto.ts][common] recipient contact fields; [ride.service.ts][ride] | Recipient and printed data | POST documents/{id}/email-deliveries, GET delivery receipt | Optional #33, recorded single address, exact XML/PDF, explicit key, bounded safe SMTP retry and ambiguous review; disabled by default | IssuanceWorkflowTest.email*, email-delivery.md |

## What the evidence establishes

The English controller contract is tested through actual OIDC and PostgreSQL.
The original upstream [issuance tests][issue-tests] and [query tests][query-tests]
stub services; matching those routes alone does not establish XML correctness.
Local typed wire mapping, actual cryptographic signing, SOAP response
classification and PDF text extraction are independent checks. Complete unsigned and signed typed documents use the unchanged original
fiscal XSDs, actual mapper and signer, and local SOAP fixtures. The
[integration guide](integration-guide.md) distinguishes the historical
fail-closed package check from the full original-schema walkthrough. No live SRI credentials or transmissions are part of local
verification.

[sri]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/sri.controller.ts
[service]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/sri.service.ts
[storage]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/xml-storage.service.ts
[ride]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/services/ride.service.ts
[issuers]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/emisores/emisores.controller.ts
[locations]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/puntos-emision/puntos-emision.controller.ts
[sequences]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/puntos-emision/secuenciales.controller.ts
[certificates]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/certificate/certificate.controller.ts
[catalogs]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/catalogos.controller.ts
[catalogadmin]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/catalogos/catalogos-admin.controller.ts
[auth]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/auth/auth.controller.ts
[tenants]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/tenants/tenants.controller.ts
[webhooks]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/webhooks/webhooks.controller.ts
[processor]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/webhooks/webhook.processor.ts
[status]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/status/status.controller.ts
[audit]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/common/services/audit.service.ts
[templates]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/template/template.controller.ts
[images]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/image/image.controller.ts
[pdf]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/pdf/pdf.controller.ts
[documents]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/document/document.controller.ts
[realtime]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/realtime/realtime.controller.ts
[realtime-service]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/realtime/realtime.service.ts
[enum]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/constants/sri.enums.ts
[common]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/src/modules/sri/dto/common.dto.ts
[issue-tests]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/test/sri-emitir.e2e-spec.ts
[query-tests]: https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/blob/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac/test/sri-consultas.e2e-spec.ts
