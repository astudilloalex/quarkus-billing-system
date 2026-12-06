package com.astudillo.billing.issuance.adapter.http;

import com.astudillo.billing.issuance.application.IssuanceRetryService;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import java.net.URI;

@Path("/documents/{id}/retry-issuance")
@Produces(MediaType.APPLICATION_JSON)
public class IssuanceRetryResource {
    private final OidcCaller caller;
    private final IssuanceRetryService retry;

    public IssuanceRetryResource(OidcCaller caller,IssuanceRetryService retry){
        this.caller=caller;this.retry=retry;
    }

    @POST
    @Operation(summary="Retry an unsubmitted failed issuance on the same fiscal document; no request body.")
    @APIResponse(responseCode="202",description="Issuance retry queued or already outstanding.")
    @APIResponse(responseCode="403",description="Billing command permission required.")
    @APIResponse(responseCode="404",description="Document not found in the authenticated tenant.")
    @APIResponse(responseCode="409",description="Document is not eligible for an issuance retry.")
    public Uni<Response> retry(@PathParam("id") String id){
        return caller.require(Permission.COMMAND).chain(context->retry.request(context,HttpInputs.uuid(id,"id")))
                .map(document->{
                    var view=DocumentStatusView.from(document);
                    return Response.accepted(view).location(URI.create("documents/"+view.id())).build();
                });
    }
}
