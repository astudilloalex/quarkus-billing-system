-- Immutable search projection derived exclusively from accepted fiscal data.
-- A guide may have several recipients (including a repeated identification).
CREATE TABLE billing.document_counterparties (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL,
    identification_number varchar(20) NOT NULL CHECK (length(btrim(identification_number))>0),
    UNIQUE (tenant_id,document_id,identification_number),
    FOREIGN KEY (tenant_id,document_id) REFERENCES billing.fiscal_documents(tenant_id,id)
);
CREATE INDEX document_counterparties_search
    ON billing.document_counterparties(tenant_id,identification_number,document_id);
CREATE INDEX fiscal_documents_created_page
    ON billing.fiscal_documents(tenant_id,accepted_at DESC,id DESC);

-- Backfill existing immutable snapshots without involving SRI. Safe for
-- pre-issuance/legacy fixtures that do not contain a typed party.
INSERT INTO billing.document_counterparties(id,tenant_id,document_id,identification_number)
SELECT gen_random_uuid(),tenant_id,document_id,jsonb_extract_path_text(party,'identificationNumber')
FROM (
    SELECT tenant_id,id AS document_id,
        CASE document_type
          WHEN 'WITHHOLDING_CERTIFICATE' THEN jsonb_extract_path(CAST(snapshot AS jsonb),'fiscalData','withheldParty')
          ELSE jsonb_extract_path(CAST(snapshot AS jsonb),'fiscalData','buyer')
        END AS party
    FROM billing.fiscal_documents
    WHERE document_type IN ('INVOICE','CREDIT_NOTE','DEBIT_NOTE','WITHHOLDING_CERTIFICATE')
    UNION ALL
    SELECT d.tenant_id,d.id,recipient.value
    FROM billing.fiscal_documents d
    CROSS JOIN LATERAL jsonb_array_elements(
        CASE WHEN jsonb_typeof(jsonb_extract_path(CAST(d.snapshot AS jsonb),'fiscalData','recipients'))='array'
             THEN jsonb_extract_path(CAST(d.snapshot AS jsonb),'fiscalData','recipients')
             ELSE CAST('[]' AS jsonb) END
    ) AS recipient(value)
    WHERE d.document_type='DISPATCH_GUIDE'
) AS parties
WHERE jsonb_typeof(jsonb_extract_path(party,'identificationNumber'))='string'
  AND length(btrim(jsonb_extract_path_text(party,'identificationNumber')))>0
  AND length(jsonb_extract_path_text(party,'identificationNumber'))<=20
ON CONFLICT (tenant_id,document_id,identification_number) DO NOTHING;

GRANT SELECT, INSERT ON billing.document_counterparties TO billing_runtime;
