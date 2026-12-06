package com.astudillo.billing.email.adapter.http;

import com.astudillo.billing.email.application.EmailService;
import com.astudillo.billing.email.domain.EmailDelivery;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

@Path("/documents/{id}/email-deliveries") @Produces(MediaType.APPLICATION_JSON)
public class EmailDeliveryResource {
    public record Accepted(UUID id,UUID documentId,EmailDelivery.Status status){}
    public record View(UUID id,UUID documentId,EmailDelivery.Status status,int attempts,String messageId,
                       Instant createdAt,Instant updatedAt,Instant lastAttemptAt,Instant sentAt){
        static View of(EmailDelivery d){return new View(d.id(),d.documentId(),d.status(),d.attempts(),d.messageId(),
                d.createdAt(),d.updatedAt(),d.lastAttemptAt(),d.sentAt());}
    }
    private final OidcCaller caller;private final EmailService service;
    public EmailDeliveryResource(OidcCaller caller,EmailService service){this.caller=caller;this.service=service;}
    @POST @Consumes(MediaType.WILDCARD)
    @APIResponse(responseCode="202",description="Explicit email delivery queued or replayed.")
    public Uni<Response> send(@PathParam("id") String id,@HeaderParam("Idempotency-Key") String key,String body){
        return caller.require(Permission.COMMAND).chain(context->{
            if(body!=null&&!body.isBlank())throw UseCaseFailure.invalid("body","Email delivery takes an empty body; the recorded recipient is used.");
            return service.accept(context,HttpInputs.uuid(id,"id"),key);
        }).map(d->Response.accepted(new Accepted(d.id(),d.documentId(),d.status()))
                .location(URI.create("documents/"+d.documentId()+"/email-deliveries/"+d.id())).build());
    }
    @GET @Path("/{deliveryId}")
    public Uni<View> get(@PathParam("id") String id,@PathParam("deliveryId") String delivery){
        return caller.require(Permission.READ).chain(context->service.get(context,HttpInputs.uuid(id,"id"),
                HttpInputs.uuid(delivery,"deliveryId")).map(View::of));
    }
}
