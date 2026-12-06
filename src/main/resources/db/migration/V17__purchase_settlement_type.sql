-- Optional purchase settlement, code 03, shares the existing physical
-- uniqueness, scope and monotonic numbering constraints.
ALTER TABLE billing.fiscal_sequences DROP CONSTRAINT fiscal_sequences_document_type_check;
ALTER TABLE billing.fiscal_sequences ADD CONSTRAINT fiscal_sequences_document_type_check
    CHECK (document_type IN ('INVOICE','PURCHASE_SETTLEMENT','CREDIT_NOTE','DEBIT_NOTE','WITHHOLDING_CERTIFICATE','DISPATCH_GUIDE'));
ALTER TABLE billing.fiscal_documents DROP CONSTRAINT fiscal_documents_document_type_check;
ALTER TABLE billing.fiscal_documents ADD CONSTRAINT fiscal_documents_document_type_check
    CHECK (document_type IN ('INVOICE','PURCHASE_SETTLEMENT','CREDIT_NOTE','DEBIT_NOTE','WITHHOLDING_CERTIFICATE','DISPATCH_GUIDE'));
