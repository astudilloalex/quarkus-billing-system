package com.astudillo.billing.numbering.application;

import com.astudillo.billing.numbering.domain.FiscalSeries;
import io.smallrye.mutiny.Uni;

public interface SequenceRepository {
    /** Must run inside the caller-owned reactive database transaction; does not commit independently. */
    Uni<Integer> allocate(FiscalSeries series);
    Uni<Integer> read(FiscalSeries series);
    /** Standalone admin initialization or forward-only cutover. */
    Uni<Integer> cutover(FiscalSeries series,int lastUsed);
}
