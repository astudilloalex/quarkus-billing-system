CREATE TABLE billing.fiscal_artifacts (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL,
    kind varchar(30) NOT NULL CHECK (kind IN ('UNSIGNED_XML','SIGNED_XML','AUTHORIZED_XML','RIDE_PDF')),
    media_type varchar(40) NOT NULL,
    byte_length bigint NOT NULL CHECK (byte_length >= 0),
    sha256 varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    content bytea NOT NULL,
    CHECK (media_type = CASE WHEN kind='RIDE_PDF' THEN 'application/pdf' ELSE 'application/xml' END),
    CHECK (byte_length=octet_length(content) AND sha256=encode(sha256(content),'hex')),
    CONSTRAINT uq_artifact_document_kind UNIQUE (tenant_id,document_id,kind),
    FOREIGN KEY (tenant_id,document_id) REFERENCES billing.fiscal_documents(tenant_id,id)
);
GRANT SELECT, INSERT ON billing.fiscal_artifacts TO billing_runtime;
