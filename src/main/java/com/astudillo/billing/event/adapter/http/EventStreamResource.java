package com.astudillo.billing.event.adapter.http;

import io.smallrye.mutiny.Multi;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.sse.*;
import org.jboss.resteasy.reactive.ResponseHeader;
import java.nio.charset.StandardCharsets;

@Path("/events")
@EventStreamEndpoint
public class EventStreamResource {
    private final EventStreamRequest request;
    private final EventStreamPoller poller;
    public EventStreamResource(EventStreamRequest request,EventStreamPoller poller){
        this.request=request;this.poller=poller;
    }

    @GET @Produces(MediaType.SERVER_SENT_EVENTS)
    @ResponseHeader(name="Cache-Control",value="no-store")
    public Multi<OutboundSseEvent> stream(@Context Sse sse){
        return poller.stream(request.start()).map(frame->switch(frame){
            case EventStreamPoller.Heartbeat ignored -> sse.newEventBuilder().comment("heartbeat").build();
            case EventStreamPoller.Event event -> {
                var data=event.value();
                yield sse.newEventBuilder().id(data.id().toString()).name(data.type()).mediaType(MediaType.TEXT_PLAIN_TYPE)
                        .data(String.class,new String(data.payload(),StandardCharsets.UTF_8)).build();
            }
        });
    }
}
