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

@Path("/establishments/{establishmentId}/emission-points")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@SecurityRequirement(name = "bearerAuth")
public class EmissionPointResource {
    private final OidcCaller caller;
    private final LocationService service;

    public EmissionPointResource(OidcCaller caller, LocationService service) {
        this.caller = caller; this.service = service;
    }

    @POST
    @Operation(summary = "Register an emission point", description = "Requires billing-admin and all ancestors active.")
    @APIResponse(responseCode = "201", description = "Emission point registered.", content = @Content(schema = @Schema(implementation = PointView.class)),
            headers = @Header(name = "Location", description = "URL of the registered record.", schema = @Schema(type = SchemaType.STRING, format = "uri")))
    @APIResponse(responseCode = "409", description = "Duplicate code or inactive ancestor.", content = @Content(schema = @Schema(ref = "#/components/schemas/Problem"), mediaType = "application/problem+json"))
    @APIResponse(responseCode = "422", ref = "#/components/responses/ValidationFailure")
    public Uni<Response> createPoint(@PathParam("establishmentId") String establishment,
            @RequestBody(required = true, content = @Content(schema = @Schema(ref = "#/components/schemas/PointCreate"))) JsonNode body,
            @Context UriInfo uri) {
        return caller.require(Permission.CONFIGURE).chain(c -> {
            var fields = new JsonFields(body, "code", "description");
            return service.createPoint(c, uuid(establishment, "establishmentId"), fields.text("code"), fields.text("description"))
                .map(p -> Response.created(uri.getAbsolutePathBuilder().path(p.id().toString()).build())
                        .entity(PointView.from(p)).build());
        });
    }

    @GET
    @Operation(summary = "List emission points", description = "UUID ascending; null nextCursor on the final page.")
    @APIResponse(responseCode = "200", description = "Page of scoped records.",
            content = @Content(schema = @Schema(ref = "#/components/schemas/PointViewList")))
    public Uni<KeysetPage<PointView>> listPoint(@PathParam("establishmentId") String establishment,
            @QueryParam("cursor") @Parameter(schema = @Schema(type = SchemaType.STRING, format = "uuid")) String cursor,
            @QueryParam("limit") @DefaultValue("20") @Parameter(schema = @Schema(type = SchemaType.INTEGER, minimum = "1", maximum = "100")) String limit,
            @QueryParam("status") @DefaultValue("ACTIVE") @Parameter(schema = @Schema(enumeration = {"ACTIVE", "INACTIVE"})) String status) {
        return caller.require(Permission.READ).chain(c -> {
            var p = ListInputs.parse(cursor, limit, status);
            return service.listPoints(c, uuid(establishment, "establishmentId"), p.status(), p.cursor(), p.limit())
                    .map(page -> page.map(PointView::from));
        });
    }

    @GET @Path("/{pointId}")
    @Operation(summary = "Read a scoped emission point", description = "Historical records remain readable.")
    public Uni<PointView> getPoint(@PathParam("establishmentId") String establishment, @PathParam("pointId") String id) {
        return caller.require(Permission.READ).chain(c -> service.getPoint(c, uuid(establishment, "establishmentId"),
                uuid(id, "pointId")).map(PointView::from));
    }

    @PATCH @Path("/{pointId}")
    @Operation(summary = "Update an emission point", description = "Requires billing-admin; omitted fields are unchanged, codes and parents are immutable.")
    public Uni<PointView> patchPoint(@PathParam("establishmentId") String establishment, @PathParam("pointId") String id,
            @RequestBody(required = true, content = @Content(schema = @Schema(ref = "#/components/schemas/PointPatch"))) JsonNode body) {
        return caller.require(Permission.CONFIGURE).chain(c -> {
            var fields = new JsonFields(body, "description", "status");
            return service.patchPoint(c, uuid(establishment, "establishmentId"), uuid(id, "pointId"),
                    fields.textChange("description"), fields.choiceChange("status", RecordStatus.class)).map(PointView::from);
        });
    }
}
