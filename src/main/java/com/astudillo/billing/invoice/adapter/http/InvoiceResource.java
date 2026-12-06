package com.astudillo.billing.invoice.adapter.http;

import com.astudillo.billing.fiscal.adapter.http.DocumentRequestReader;
import com.astudillo.billing.invoice.application.*;
import com.astudillo.billing.issuance.adapter.http.IssuanceResponses;
import com.astudillo.billing.issuance.application.IssuanceService;
import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.media.*;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;

@Path("/invoices")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class InvoiceResource {
    private final OidcCaller caller;
    private final IssuanceService issuance;
    private final InvoiceValidation validation;
    private final InvoicePreviewService previews;

    public InvoiceResource(OidcCaller caller,IssuanceService issuance,InvoiceValidation validation,InvoicePreviewService previews){
        this.caller=caller;this.issuance=issuance;this.validation=validation;this.previews=previews;
    }

    @POST
    public Uni<Response> issue(@HeaderParam("Idempotency-Key") String key,@HeaderParam("Prefer") String prefer,
            @RequestBody(required=true,content=@Content(schema=@Schema(ref="#/components/schemas/InvoiceRequest"))) JsonNode body){
        return caller.require(Permission.COMMAND).chain(context->{
            var request=DocumentRequestReader.read(body,DocumentType.INVOICE,false);
            return issuance.accept(context,request.command(),key,validation,IssuanceResponses.waitPreference(prefer))
                    .map(IssuanceResponses::accepted);
        });
    }

    @POST @Path("/preview") @Produces(MediaType.APPLICATION_XML)
    public Uni<Response> preview(@RequestBody(required=true,content=@Content(schema=@Schema(ref="#/components/schemas/InvoicePreviewRequest"))) JsonNode body){
        return caller.require(Permission.COMMAND).chain(context->{
            var request=DocumentRequestReader.read(body,DocumentType.INVOICE,true);
            return previews.preview(context,request.command(),request.previewSequence()).map(bytes->
                    Response.ok(bytes,MediaType.APPLICATION_XML).header("Cache-Control","no-store").build());
        });
    }
}
