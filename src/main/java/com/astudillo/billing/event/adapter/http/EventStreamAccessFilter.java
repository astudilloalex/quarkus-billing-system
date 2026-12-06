package com.astudillo.billing.event.adapter.http;

import com.astudillo.billing.event.application.EventFeedService;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import org.jboss.resteasy.reactive.server.ServerRequestFilter;

/** REST SSE writes its headers before subscribing. Resolve authorization and
 * the durable cursor in a reactive request filter, before that boundary. */
@ApplicationScoped
public class EventStreamAccessFilter {
    private final OidcCaller caller;
    private final EventFeedService feed;
    private final EventStreamRequest request;
    public EventStreamAccessFilter(OidcCaller caller,EventFeedService feed,EventStreamRequest request){
        this.caller=caller;this.feed=feed;this.request=request;
    }
    @EventStreamEndpoint
    @ServerRequestFilter(priority=Priorities.AUTHORIZATION+1)
    public Uni<Void> validate(ContainerRequestContext http){
        String cursor=http.getHeaderString("Last-Event-ID");
        return caller.require(Permission.READ).chain(context->feed.open(context,cursor,caller.expiresAt()))
                .invoke(request::authorize).replaceWithVoid();
    }
}
