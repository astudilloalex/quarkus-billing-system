package com.astudillo.billing.location.adapter.http;

import com.astudillo.billing.location.application.LocationService;
import com.astudillo.billing.location.adapter.http.LocationViews.*;
import com.astudillo.billing.shared.adapter.http.*;
import com.astudillo.billing.shared.application.KeysetPage;
import com.astudillo.billing.shared.domain.RecordStatus;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.headers.Header;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;

import static com.astudillo.billing.shared.adapter.http.HttpInputs.uuid;

@Path("/issuers/{issuerId}/establishments")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@SecurityRequirement(name = "bearerAuth")
public class EstablishmentResource {
    private final OidcCaller caller;
    private final LocationService service;

    public EstablishmentResource(OidcCaller caller, LocationService service) {
        this.caller = caller; this.service = service;
    }

    @POST
    @Operation(summary = "Register an establishment", description = "Requires billing-admin and all ancestors active.")
    @APIResponse(responseCode = "201", description = "Establishment registered.", content = @Content(schema = @Schema(implementation = EstablishmentView.class)),
            headers = @Header(name = "Location", description = "URL of the registered record.", schema = @Schema(type = SchemaType.STRING, format = "uri")))
    @APIResponse(responseCode = "409", description = "Duplicate code or inactive ancestor.", content = @Content(schema = @Schema(ref = "#/components/schemas/Problem"), mediaType = "application/problem+json"))
    @APIResponse(responseCode = "422", ref = "#/components/responses/ValidationFailure")
    public Uni<Response> createEst(@PathParam("issuerId") String issuer,
            @RequestBody(required = true, content = @Content(schema = @Schema(ref = "#/components/schemas/EstablishmentCreate"))) JsonNode body,
            @Context UriInfo uri) {
        return caller.require(Permission.CONFIGURE).chain(c -> {
            var fields = new JsonFields(body, "code", "address");
            return service.createEstablishment(c, uuid(issuer, "issuerId"), fields.text("code"), fields.text("address"))
                .map(e -> Response.created(uri.getAbsolutePathBuilder().path(e.id().toString()).build())
                        .entity(EstablishmentView.from(e)).build());
        });
    }

    @GET
    @Operation(summary = "List establishments", description = "UUID ascending; null nextCursor on the final page.")
    @APIResponse(responseCode = "200", description = "Page of scoped records.",
            content = @Content(schema = @Schema(ref = "#/components/schemas/EstablishmentViewList")))
    public Uni<KeysetPage<EstablishmentView>> listEst(@PathParam("issuerId") String issuer,
            @QueryParam("cursor") @Parameter(schema = @Schema(type = SchemaType.STRING, format = "uuid")) String cursor,
            @QueryParam("limit") @DefaultValue("20") @Parameter(schema = @Schema(type = SchemaType.INTEGER, minimum = "1", maximum = "100")) String limit,
            @QueryParam("status") @DefaultValue("ACTIVE") @Parameter(schema = @Schema(enumeration = {"ACTIVE", "INACTIVE"})) String status) {
        return caller.require(Permission.READ).chain(c -> {
            var p = ListInputs.parse(cursor, limit, status);
            return service.listEstablishments(c, uuid(issuer, "issuerId"), p.status(), p.cursor(), p.limit())
                    .map(page -> page.map(EstablishmentView::from));
        });
    }

    @GET @Path("/{establishmentId}")
    @Operation(summary = "Read a scoped establishment", description = "Historical records remain readable.")
    public Uni<EstablishmentView> getEst(@PathParam("issuerId") String issuer, @PathParam("establishmentId") String id) {
        return caller.require(Permission.READ).chain(c -> service.getEstablishment(c, uuid(issuer, "issuerId"),
                uuid(id, "establishmentId")).map(EstablishmentView::from));
    }

    @PATCH @Path("/{establishmentId}")
    @Operation(summary = "Update an establishment", description = "Requires billing-admin; omitted fields are unchanged, codes and parents are immutable.")
    public Uni<EstablishmentView> patchEst(@PathParam("issuerId") String issuer, @PathParam("establishmentId") String id,
            @RequestBody(required = true, content = @Content(schema = @Schema(ref = "#/components/schemas/EstablishmentPatch"))) JsonNode body) {
        return caller.require(Permission.CONFIGURE).chain(c -> {
            var fields = new JsonFields(body, "address", "status");
            return service.patchEstablishment(c, uuid(issuer, "issuerId"), uuid(id, "establishmentId"),
                    fields.textChange("address"), fields.choiceChange("status", RecordStatus.class)).map(EstablishmentView::from);
        });
    }

}
