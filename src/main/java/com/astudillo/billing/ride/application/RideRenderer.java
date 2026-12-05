package com.astudillo.billing.ride.application;

import com.astudillo.billing.document.domain.FiscalDocument;
import io.smallrye.mutiny.Uni;

/** Local rendering port. Caller supplies immutable authorized document and exact stored XML artifacts. */
public interface RideRenderer {
    Uni<byte[]> render(FiscalDocument document,byte[] authorizationWrapper,byte[] signedReceipt);
}
