package com.astudillo.billing.event.application;

import com.astudillo.billing.document.domain.*;
import com.astudillo.billing.event.domain.DocumentEvent;
import io.smallrye.mutiny.Uni;
import java.util.*;

/** Append in the same transaction as a document transition; feed reads are tenant-scoped. */
public interface DocumentEventRepository {
    Uni<Void> append(FiscalDocument document,DocumentTransition transition);
    Uni<Optional<DocumentEvent>> findEvent(UUID tenant,UUID event);
    Uni<Long> head(UUID tenant);
    Uni<List<DocumentEvent>> after(UUID tenant,long position,int limit);
}
