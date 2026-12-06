package com.astudillo.billing.dispatchguide.adapter.http;

import com.astudillo.billing.dispatchguide.application.DispatchGuideValidation;
import com.astudillo.billing.fiscal.adapter.http.DocumentRequestReader;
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

@Path("/dispatch-guides")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class DispatchGuideResource {
    private final OidcCaller caller;
    private final IssuanceService issuance;
    private final DispatchGuideValidation validation;
    public DispatchGuideResource(OidcCaller caller,IssuanceService issuance,DispatchGuideValidation validation){
        this.caller=caller;this.issuance=issuance;this.validation=validation;
    }
    @POST
    public Uni<Response> issue(@HeaderParam("Idempotency-Key") String key,@HeaderParam("Prefer") String prefer,
            @RequestBody(required=true,content=@Content(schema=@Schema(ref="#/components/schemas/DispatchGuideRequest"))) JsonNode body){
        return caller.require(Permission.COMMAND).chain(context->{
            var request=DocumentRequestReader.read(body,DocumentType.DISPATCH_GUIDE,false);
            return issuance.accept(context,request.command(),key,validation,IssuanceResponses.waitPreference(prefer))
                    .map(IssuanceResponses::accepted);
        });
    }
}
