package com.astudillo.billing.audit.application;

import com.astudillo.billing.audit.domain.AuditEvent;
import com.astudillo.billing.audit.domain.AuditEvent.*;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.*;

@ApplicationScoped
public class AuditService {
    private final AuditRepository repository;
    private final Clock clock;
    private final CorrelationProvider correlations;
    public AuditService(AuditRepository repository,Clock clock,CorrelationProvider correlations){this.repository=repository;this.clock=clock;this.correlations=correlations;}
    public Uni<Void> recorded(CallerContext caller,Action action,ResourceType type,UUID resource){
        return repository.append(new AuditEvent(UUID.randomUUID(),caller.tenantId(),clock.instant().truncatedTo(ChronoUnit.MICROS),
                caller.subject(),action,type,resource,correlations.current(),null,null));
    }
    public record Page(List<AuditEvent> items,AuditRepository.Cursor next){}
    public Uni<Page> search(CallerContext caller,AuditRepository.Filter filter,int limit){
        if(!caller.permits(CallerContext.Permission.CONFIGURE))throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,"FORBIDDEN","You do not have permission for this operation.");
        KeysetPage.validateLimit(limit);
        if(filter.from()!=null&&filter.to()!=null&&filter.from().isAfter(filter.to()))throw UseCaseFailure.invalid("from","From must not be later than to.");
        return repository.search(caller.tenantId(),filter,limit+1).map(rows->{
            var items=List.copyOf(rows.subList(0,Math.min(rows.size(),limit)));
            var last=items.isEmpty()?null:items.getLast();
            return new Page(items,rows.size()>limit?new AuditRepository.Cursor(last.occurredAt(),last.id()):null);
        });
    }
}
