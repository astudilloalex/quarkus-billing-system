# Migration coverage

Reference baseline: [pinned upstream revision b41a7c79ba3fb2f0977efd3065bc126e1d9651ac](https://github.com/AngeloBarzolaVillamar/open-api-facturacion-sri/tree/b41a7c79ba3fb2f0977efd3065bc126e1d9651ac).

| Reference capability | Migration boundary | Reason |
| --- | --- | --- |
| Local cancellation of queued issuance | Implemented in #26; authenticated, transactional, before worker claim or reception marker | Preserve numbers, idempotency and local history |
| Recipient approval, SRI annulment of issued documents, bulk annulment | Deliberately outside local cancellation scope | Separate official fiscal workflows; no SOAP annulment or tax-revocation claim |
| Resubmission during synchronization | Replaced by authorization-only reconciliation (#19) | Never replay a potentially transmitted receipt; inspect the original key |
