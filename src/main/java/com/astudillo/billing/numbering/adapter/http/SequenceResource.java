package com.astudillo.billing.numbering.adapter.http;

import com.astudillo.billing.numbering.application.SequenceService;
import com.astudillo.billing.shared.adapter.http.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.*;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import java.util.UUID;

@Path("/emission-points/{id}/sequences/{documentType}")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@SecurityRequirement(name="bearerAuth")
public class SequenceResource {
    public record View(UUID emissionPointId,DocumentType documentType,SriEnvironment environment,int lastUsed) {}
    private final OidcCaller caller;
    private final SequenceService service;
    public SequenceResource(OidcCaller caller,SequenceService service) {this.caller=caller;this.service=service;}

    @GET
    @Operation(summary="Read the last committed fiscal sequence",description="Administrator only; does not allocate a number.")
    public Uni<View> read(@PathParam("id") String id,@PathParam("documentType") String type,@QueryParam("environment") String environment) {
        return caller.require(Permission.CONFIGURE).chain(c -> {
            UUID point=HttpInputs.uuid(id,"id");
            DocumentType doc=choice(type,DocumentType.class,"documentType");
            SriEnvironment env=choice(environment,SriEnvironment.class,"environment");
            return service.read(c,point,doc,env).map(n -> new View(point,doc,env,n));
        });
    }

    @PUT
    @Operation(summary="Initialize or advance a fiscal series",description="Administrator only; never decreases a committed counter.")
    public Uni<View> cutover(@PathParam("id") String id,@PathParam("documentType") String type,@QueryParam("environment") String environment,
            @RequestBody(required=true,content=@Content(schema=@Schema(ref="#/components/schemas/SequenceCutover"))) JsonNode body) {
        return caller.require(Permission.CONFIGURE).chain(c -> {
            UUID point=HttpInputs.uuid(id,"id");
            DocumentType doc=choice(type,DocumentType.class,"documentType");
            SriEnvironment env=choice(environment,SriEnvironment.class,"environment");
            new JsonFields(body,"lastUsed");
            var n=body.get("lastUsed");
            if(n==null || !n.isIntegralNumber() || !n.canConvertToInt()) throw UseCaseFailure.invalid("lastUsed","An integer in 0–999999999 is required.");
            return service.cutover(c,point,doc,env,n.intValue()).map(last -> new View(point,doc,env,last));
        });
    }

    private static <E extends Enum<E>> E choice(String value,Class<E> type,String field) {
        try { return Enum.valueOf(type,value); }
        catch (IllegalArgumentException | NullPointerException e) { throw UseCaseFailure.invalid(field,"Unknown or missing value."); }
    }
}
