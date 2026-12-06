package com.astudillo.billing.issuer.adapter.http;

import com.astudillo.billing.issuer.application.IssuerService;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.adapter.http.JsonFields;
import com.astudillo.billing.shared.adapter.http.ListInputs;
import com.astudillo.billing.shared.application.KeysetPage;
import com.astudillo.billing.shared.domain.RecordStatus;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;

@Path("/issuers")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class IssuerResource {
    private final OidcCaller caller;
    private final IssuerService service;

    public IssuerResource(OidcCaller caller, IssuerService service) {
        this.caller = caller;
        this.service = service;
    }

    @POST
    @APIResponse(responseCode = "201", description = "Issuer registered.",
            content = @Content(schema = @Schema(implementation = IssuerView.class)))
    public Uni<Response> create(@RequestBody(required = true, content = @Content(
            schema = @Schema(ref = "#/components/schemas/IssuerCreate"))) JsonNode body, @Context UriInfo uri) {
        return caller.require(Permission.CONFIGURE).chain(context -> {
            var fields = new JsonFields(body, "taxId", "legalName", "tradeName", "headOfficeAddress",
                    "accountingRequired", "specialTaxpayerNumber", "withholdingAgentCode", "isdWithholdingAgent", "rimpeTaxpayer", "environment");
            var input = new IssuerService.Create(fields.text("taxId"), fields.text("legalName"), fields.text("tradeName"),
                    fields.text("headOfficeAddress"), fields.bool("accountingRequired", false),
                    fields.text("specialTaxpayerNumber"), fields.text("withholdingAgentCode"),
                    fields.bool("rimpeTaxpayer", false), fields.choice("environment", SriEnvironment.class, SriEnvironment.TEST),
                    fields.bool("isdWithholdingAgent", false));
            return service.create(context, input).map(issuer -> Response.created(
                    uri.getAbsolutePathBuilder().path(issuer.id().toString()).build()).entity(IssuerView.from(issuer)).build());
        });
    }

    @GET
    @APIResponse(responseCode = "200", description = "Issuers sorted by UUID; null nextCursor on the final page.",
            content = @Content(schema = @Schema(ref = "#/components/schemas/IssuerList")))
    public Uni<KeysetPage<IssuerView>> list(@QueryParam("cursor") String cursor,
                                           @QueryParam("limit") @DefaultValue("20")
                                           @Parameter(schema = @Schema(type = SchemaType.INTEGER, minimum = "1",
                                                   maximum = "100", defaultValue = "20")) String limit,
                                           @QueryParam("status") @DefaultValue("ACTIVE") String status) {
        return caller.require(Permission.READ).chain(context -> {
            var list = ListInputs.parse(cursor, limit, status);
            return service.list(context, list.status(), list.cursor(), list.limit()).map(page -> page.map(IssuerView::from));
        });
    }

    @GET @Path("/{issuerId}")
    public Uni<IssuerView> get(@PathParam("issuerId") String id) {
        return caller.require(Permission.READ).chain(context ->
                service.get(context, HttpInputs.uuid(id, "issuerId")).map(IssuerView::from));
    }

    @PATCH @Path("/{issuerId}")
    public Uni<IssuerView> patch(@PathParam("issuerId") String id,
            @RequestBody(required = true, content = @Content(
                    schema = @Schema(ref = "#/components/schemas/IssuerPatch"))) JsonNode body) {
        return caller.require(Permission.CONFIGURE).chain(context -> {
            var fields = new JsonFields(body, "legalName", "tradeName", "headOfficeAddress", "accountingRequired",
                    "specialTaxpayerNumber", "withholdingAgentCode", "isdWithholdingAgent", "rimpeTaxpayer", "environment", "status");
            var input = new IssuerService.Patch(fields.textChange("legalName"), fields.textChange("tradeName"),
                    fields.textChange("headOfficeAddress"), fields.booleanChange("accountingRequired"),
                    fields.textChange("specialTaxpayerNumber"), fields.textChange("withholdingAgentCode"),
                    fields.booleanChange("rimpeTaxpayer"), fields.choiceChange("environment", SriEnvironment.class),
                    fields.choiceChange("status", RecordStatus.class), fields.booleanChange("isdWithholdingAgent"));
            return service.patch(context, HttpInputs.uuid(id, "issuerId"), input).map(IssuerView::from);
        });
    }
}
