package com.astudillo.billing.issuance.adapter.http;

import com.astudillo.billing.document.application.DocumentRepository;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;

@Path("/documents")
@Produces(MediaType.APPLICATION_JSON)
public class DocumentStatusResource {
    private final OidcCaller caller;
    private final DocumentRepository documents;
    public DocumentStatusResource(OidcCaller caller,DocumentRepository documents){this.caller=caller;this.documents=documents;}

    @GET @Path("/{id}")
    @APIResponse(responseCode="200",description="Current local document status; this read never submits to SRI.")
    @APIResponse(responseCode="404",description="Document not found in the authenticated tenant.")
    public Uni<DocumentStatusView> get(@PathParam("id") String id){
        return caller.require(Permission.READ).chain(context->documents.findDocument(context.tenantId(),HttpInputs.uuid(id,"id"))
                .map(found->DocumentStatusView.from(found.orElseThrow(()->new UseCaseFailure(
                        UseCaseFailure.Kind.NOT_FOUND,"NOT_FOUND","The resource was not found.")))));
    }
}
