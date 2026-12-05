package com.astudillo.billing.issuance.application;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.issuance.domain.IssuanceMetadata.ReviewReason;
import io.smallrye.mutiny.Uni;
import java.util.UUID;

/**
 * Local preparation boundary. The production bridge will use the official
 * FiscalXml/FiscalSigner adapters. No network call or database transaction.
 */
public interface IssuancePreparation {
    Uni<byte[]> unsigned(FiscalDocument document);
    Uni<byte[]> sign(FiscalDocument document,UUID certificateVersion,byte[] unsigned);
    Uni<Void> validateSigned(FiscalDocument document,byte[] signed);

    final class Failure extends RuntimeException {
        private final ReviewReason reason;
        public Failure(ReviewReason reason){super("Local fiscal preparation failed.");this.reason=reason;}
        public ReviewReason reason(){return reason;}
    }
}
