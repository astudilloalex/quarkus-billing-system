package com.astudillo.billing.document.adapter.http;

import com.astudillo.billing.document.application.CancellationService;
import com.astudillo.billing.shared.adapter.http.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.media.*;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;

@Path("/documents/{id}/cancel")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class CancellationResource {
    private final OidcCaller caller;
    private final CancellationService cancellation;
    public CancellationResource(OidcCaller caller,CancellationService cancellation){this.caller=caller;this.cancellation=cancellation;}

    @POST
    public Uni<CancellationService.Result> cancel(@PathParam("id") String id,
            @RequestBody(required=true,content=@Content(schema=@Schema(ref="#/components/schemas/CancellationRequest"))) JsonNode body){
        return caller.require(Permission.COMMAND).chain(context->{
            if(body==null||!body.isObject())throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"MALFORMED_REQUEST","A JSON object is required.");
            var fields=new JsonFields(body,"reason");
            return cancellation.cancel(context,HttpInputs.uuid(id,"id"),fields.text("reason"));
        });
    }
}
