package com.astudillo.billing.xml.application;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import io.smallrye.mutiny.Uni;

/** Preparation and local validation of a fiscal document; call outside database transactions. */
public interface FiscalXml {
    enum Stage { UNSIGNED, SIGNED, COMPLETE_SCHEMA }
    enum Validation { FULL_SCHEMA, DEFERRED_TO_SIGNATURE }

    record Prepared(byte[] bytes, Validation validation) {
        public Prepared { bytes=bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }

    Uni<Prepared> prepare(FiscalDocument document);
    Uni<Validation> validate(DocumentType type,String version,byte[] bytes,Stage stage);
}
