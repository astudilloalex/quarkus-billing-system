package com.astudillo.billing.event.application;

import com.astudillo.billing.event.domain.DocumentEvent;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@ApplicationScoped
public class EventFeedService {
    /** Fully authorized, tenant-bound cursor, resolved before streaming. */
    public record Start(UUID tenantId,long position,Instant expiresAt){}
    private final DocumentEventRepository events;
    private final Clock clock;
    public EventFeedService(DocumentEventRepository events,Clock clock){this.events=events;this.clock=clock;}

    public Uni<Start> open(CallerContext caller,String lastEventId,Instant expiresAt){
        if(!caller.permits(CallerContext.Permission.READ))throw new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,
                "FORBIDDEN","You do not have permission for this operation.");
        if(!clock.instant().isBefore(expiresAt))throw expired();
        UUID tenant=caller.tenantId();
        // Empty Last-Event-ID represents a reset cursor, equivalent to no ID.
        Uni<Long> position;
        if(lastEventId==null||lastEventId.isEmpty())position=events.head(tenant);
        else{
            UUID id;
            try{
                id=UUID.fromString(lastEventId);
                if(!id.toString().equalsIgnoreCase(lastEventId))throw new IllegalArgumentException();
            }catch(IllegalArgumentException invalid){throw unavailable();}
            position=events.findEvent(tenant,id).map(found->found.orElseThrow(EventFeedService::unavailable).position());
        }
        return position.map(value->{
            if(!clock.instant().isBefore(expiresAt))throw expired();
            return new Start(tenant,value,expiresAt);
        });
    }

    public Uni<List<DocumentEvent>> page(Start start,long position,int limit){
        return events.after(start.tenantId(),position,limit);
    }
    private static UseCaseFailure unavailable(){return new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,
            "EVENT_CURSOR_UNAVAILABLE","The event cursor is unavailable. Refresh the document list and reconnect.");}
    private static UseCaseFailure expired(){return new UseCaseFailure(UseCaseFailure.Kind.UNAUTHENTICATED,
            "UNAUTHENTICATED","Authentication is required.");}
}
