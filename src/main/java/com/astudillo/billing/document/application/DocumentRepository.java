package com.astudillo.billing.document.application;

import com.astudillo.billing.document.domain.*;
import io.smallrye.mutiny.Uni;
import java.util.*;

public interface DocumentRepository {
    enum Outcome { APPLIED, NO_OP, INVALID, STALE, NOT_FOUND }
    record TransitionResult(Outcome outcome, FiscalDocument document) {}

    /** Inserts the accepted document and initial event in the same transaction. */
    Uni<FiscalDocument> insert(FiscalDocument document,String actor,String source);
    Uni<Optional<FiscalDocument>> findDocument(UUID tenant,UUID document);
    /** Caller-owned transaction; lock after the relevant issuance job row. */
    Uni<Optional<FiscalDocument>> lockDocument(UUID tenant,UUID document);
    Uni<TransitionResult> transition(UUID tenant,UUID document,long expectedVersion,DocumentState expectedState,TransitionCommand command);
    Uni<List<DocumentTransition>> history(UUID tenant,UUID document);
}
