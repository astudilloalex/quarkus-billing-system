package com.astudillo.billing.webhook.adapter.http;

import com.astudillo.billing.shared.adapter.http.*;
import com.astudillo.billing.shared.application.*;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.astudillo.billing.webhook.application.WebhookService;
import com.astudillo.billing.webhook.domain.*;
import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.media.*;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import java.net.URI;
import java.time.Instant;
import java.util.*;

@Path("/webhooks")
@Produces(MediaType.APPLICATION_JSON)
public class WebhookResource {
    public record View(UUID id,String name,String url,List<String> eventTypes,UUID issuerId,boolean enabled,Instant createdAt,Instant updatedAt){
        static View of(WebhookSubscription.Metadata m){
            return new View(m.id(),m.name(),m.url().toASCIIString(),m.eventTypes(),m.issuerId(),m.enabled(),m.createdAt(),m.updatedAt());
        }
    }
    public record SecretView(UUID id,String secret){@Override public String toString(){return "SecretView[REDACTED]";}}
    private final OidcCaller caller;
    private final WebhookService service;
    public WebhookResource(OidcCaller caller,WebhookService service){this.caller=caller;this.service=service;}

    @POST @Consumes(MediaType.APPLICATION_JSON)
    @APIResponse(responseCode="201",description="Subscription created. The generated secret is returned only by this command.",
            content=@Content(schema=@Schema(implementation=SecretView.class)))
    public Uni<Response> create(@RequestBody(required=true,content=@Content(schema=@Schema(ref="#/components/schemas/WebhookCreate"))) JsonNode body){
        return caller.require(Permission.CONFIGURE).chain(context->{
            var fields=new JsonFields(body,"name","url","eventTypes","issuerId");
            var input=new WebhookService.Create(fields.text("name"),fields.text("url"),types(body),optionalUuid(fields.text("issuerId"),"issuerId"));
            return service.create(context,input).map(created->Response.created(URI.create("webhooks/"+created.subscription().id()))
                    .entity(new SecretView(created.subscription().id(),created.secret())).header("Cache-Control","no-store").build());
        });
    }
    @GET
    public Uni<KeysetPage<View>> list(@QueryParam("cursor") String cursor,@QueryParam("limit") @DefaultValue("20") String limit){
        return caller.require(Permission.CONFIGURE).chain(context->service.list(context,optionalUuid(cursor,"cursor"),HttpInputs.integer(limit,"limit")).map(page->page.map(View::of)));
    }
    @GET @Path("/{id}")
    public Uni<View> get(@PathParam("id") String id){
        return caller.require(Permission.CONFIGURE).chain(context->service.get(context,HttpInputs.uuid(id,"id")).map(View::of));
    }
    @PATCH @Path("/{id}") @Consumes(MediaType.APPLICATION_JSON)
    public Uni<View> patch(@PathParam("id") String id,@RequestBody(required=true,content=@Content(schema=@Schema(ref="#/components/schemas/WebhookPatch"))) JsonNode body){
        return caller.require(Permission.CONFIGURE).chain(context->{
            var fields=new JsonFields(body,"eventTypes","issuerId","enabled");
            var input=new WebhookService.Patch(body.has("eventTypes")?Change.supplied(types(body)):Change.absent(),
                    body.has("issuerId")?Change.supplied(optionalUuid(fields.text("issuerId"),"issuerId")):Change.absent(),fields.booleanChange("enabled"));
            return service.patch(context,HttpInputs.uuid(id,"id"),input).map(View::of);
        });
    }
    @DELETE @Path("/{id}")
    public Uni<Response> delete(@PathParam("id") String id){
        return caller.require(Permission.CONFIGURE).chain(context->service.disable(context,HttpInputs.uuid(id,"id")))
                .replaceWith(Response.noContent().build());
    }
    @POST @Path("/{id}/rotate-secret")
    public Uni<Response> rotate(@PathParam("id") String id){
        return caller.require(Permission.CONFIGURE).chain(context->service.rotate(context,HttpInputs.uuid(id,"id")))
                .map(created->Response.ok(new SecretView(created.subscription().id(),created.secret())).header("Cache-Control","no-store").build());
    }
    @GET @Path("/{id}/deliveries")
    public Uni<KeysetPage<WebhookDelivery.Summary>> deliveries(@PathParam("id") String id,@QueryParam("cursor") String cursor,
            @QueryParam("limit") @DefaultValue("20") String limit){
        return caller.require(Permission.CONFIGURE).chain(context->service.deliveries(context,HttpInputs.uuid(id,"id"),
                optionalUuid(cursor,"cursor"),HttpInputs.integer(limit,"limit")));
    }
    private static UUID optionalUuid(String value,String field){return value==null?null:HttpInputs.uuid(value,field);}
    private static List<String> types(JsonNode body){
        var array=body.get("eventTypes");
        if(array==null||!array.isArray()||array.isEmpty()||array.size()>WebhookSubscription.EVENT_TYPES.size())
            throw UseCaseFailure.invalid("eventTypes","Choose one or more supported document event names.");
        var result=new ArrayList<String>();
        for(var item:array){
            if(!item.isTextual())throw UseCaseFailure.invalid("eventTypes","Event names must be strings.");
            result.add(item.textValue());
        }
        return List.copyOf(result);
    }
}
