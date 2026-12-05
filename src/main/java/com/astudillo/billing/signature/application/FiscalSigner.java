package com.astudillo.billing.signature.application;

import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.UUID;

/** Signs validated unsigned fiscal XML outside a database transaction. */
public interface FiscalSigner {
    record Signed(byte[] bytes,String certificateFingerprint,Instant signedAt) {
        public Signed {bytes=bytes.clone();}
        @Override public byte[] bytes(){return bytes.clone();}
    }
    Uni<Signed> sign(UUID tenant,UUID issuer,UUID certificateVersion,byte[] unsignedXml);
}
