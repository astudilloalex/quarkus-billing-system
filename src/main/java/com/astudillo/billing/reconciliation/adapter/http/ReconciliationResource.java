package com.astudillo.billing.reconciliation.adapter.http;

import com.astudillo.billing.issuance.adapter.http.DocumentStatusView;
import com.astudillo.billing.reconciliation.application.AuthorizationLookupCoordinator;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import java.net.URI;

@Path("/documents/{id}/reconcile")
@Produces(MediaType.APPLICATION_JSON)
public class ReconciliationResource {
    private final OidcCaller caller;
    private final AuthorizationLookupCoordinator coordinator;

    public ReconciliationResource(OidcCaller caller,AuthorizationLookupCoordinator coordinator){
        this.caller=caller;this.coordinator=coordinator;
    }

    @POST
    @Operation(summary="Enqueue or coalesce one authorization lookup; no request body or reception.")
    @APIResponse(responseCode="202",description="Authorization lookup queued or already outstanding.")
    @APIResponse(responseCode="404",description="Document not found in the authenticated tenant.")
    @APIResponse(responseCode="409",description="Document is not eligible for reconciliation.")
    public Uni<Response> reconcile(@PathParam("id") String id){
        return caller.require(Permission.COMMAND).chain(context->coordinator.request(context,HttpInputs.uuid(id,"id")))
                .map(document->{
                    var view=DocumentStatusView.from(document);
                    return Response.accepted(view).location(URI.create("/api/v1/documents/"+view.id())).build();
                });
    }
}
