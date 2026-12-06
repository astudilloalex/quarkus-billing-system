package com.astudillo.billing.reconciliation.adapter.http;

import com.astudillo.billing.issuance.adapter.http.DocumentStatusView;
import com.astudillo.billing.reconciliation.application.ReceptionResubmission;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import java.net.URI;

@Path("/documents/{id}/resubmit")
@Produces(MediaType.APPLICATION_JSON)
public class ResubmissionResource {
    private final OidcCaller caller;
    private final ReceptionResubmission service;

    public ResubmissionResource(OidcCaller caller, ReceptionResubmission service) {
        this.caller = caller;
        this.service = service;
    }

    @POST
    @Operation(summary="Recover an uncertain reception with the stored signed XML after a fresh empty authorization lookup.")
    @APIResponse(responseCode="202", description="Recovery accepted or previously requested with this key.")
    @APIResponse(responseCode="400", description="Missing or invalid Idempotency-Key.")
    @APIResponse(responseCode="403", description="Billing command permission required.")
    @APIResponse(responseCode="404", description="Document not found in the authenticated tenant.")
    @APIResponse(responseCode="409", description="Document or current lookup cycle is not eligible.")
    public Uni<Response> resubmit(@PathParam("id") String id,
                                  @Parameter(required=true) @HeaderParam("Idempotency-Key") String key) {
        return caller.require(Permission.COMMAND).chain(context -> service.request(context, HttpInputs.uuid(id, "id"), key))
                .map(document -> {
                    var view = DocumentStatusView.from(document);
                    return Response.accepted(view).location(URI.create("documents/" + view.id())).build();
                });
    }
}
