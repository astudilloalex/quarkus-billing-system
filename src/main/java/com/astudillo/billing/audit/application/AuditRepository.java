package com.astudillo.billing.audit.application;

import com.astudillo.billing.audit.domain.AuditEvent;
import io.smallrye.mutiny.Uni;
import java.time.Instant;
import java.util.*;

public interface AuditRepository {
    record Cursor(Instant at,UUID id){}
    record Filter(AuditEvent.Action action,AuditEvent.ResourceType resourceType,UUID resourceId,Instant from,Instant to,Cursor after){}
    Uni<Void> append(AuditEvent event);
    Uni<List<AuditEvent>> search(UUID tenant,Filter filter,int limit);
}
