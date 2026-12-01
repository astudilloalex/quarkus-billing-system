package com.astudillo.billing.job.application;

import com.astudillo.billing.job.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.Instant;

/**
 * Only references and the current lease are passed. Handlers must recheck the document state
 * and claim token in the transaction authorizing any externally visible side effect.
 */
public interface JobHandler {
    JobKind kind();
    Uni<Result> handle(BillingJob claim);

    sealed interface Result permits Completed,Deferred,Failed {}
    record Completed() implements Result {}
    record Deferred(Instant due) implements Result {}
    record Failed(FailureCategory category,boolean retryable) implements Result {}
}
