package com.astudillo.billing.catalog.adapter.http;

import com.astudillo.billing.catalog.application.CatalogService;
import com.astudillo.billing.catalog.domain.*;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.KeysetPage;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.adapter.oidc.OidcCaller;
import com.astudillo.billing.tenant.application.CallerContext.Permission;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;

@Path("/catalogs/{catalog}")
@Produces(MediaType.APPLICATION_JSON)
@SecurityRequirement(name = "bearerAuth")
public class CatalogResource {
    private final OidcCaller caller;
    private final CatalogService service;

    public CatalogResource(OidcCaller caller, CatalogService service) {
        this.caller = caller; this.service = service;
    }

    public record EntryView(String code, String description,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String parentCode,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String taxFamily,
                            @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal percentage,
                            String classification, LocalDate effectiveFrom, LocalDate effectiveUntil,
                            String sourceUrl, String sourceRevision, String sourceSection, boolean applicationData) {
        static EntryView from(CatalogEntry e) {
            return new EntryView(e.code(), e.description(), e.parentCode().isEmpty() ? null : e.parentCode(),
                    e.taxFamily(), e.percentage(), e.classification(), e.effectiveFrom(), e.effectiveUntil(),
                    e.sourceUrl(), e.sourceRevision(), e.sourceSection(), e.applicationData());
        }
    }

    @GET
    @Operation(summary = "List a dated SRI catalog", description = "All billing roles; date defaults to today in America/Guayaquil. Sorted by parent code then code; use nextCursor as cursor. Catalog data is read-only.")
    @APIResponse(responseCode = "200", description = "Dated catalog page.",
            content = @Content(schema = @Schema(ref = "#/components/schemas/CatalogPage")))
    public Uni<KeysetPage<EntryView>> list(@PathParam("catalog")
            @Parameter(schema = @Schema(enumeration = {"tax-rates", "withholding-codes", "payment-methods",
                    "identification-types", "supporting-document-types", "transfer-reasons", "foreign-payment-countries", "isd-import-subheadings"})) String name,
            @QueryParam("effectiveOn") @Parameter(schema = @Schema(type = SchemaType.STRING, format = "date")) String rawDate,
            @QueryParam("cursor") @Parameter(schema = @Schema(type = SchemaType.STRING, format = "uuid")) String cursor,
            @QueryParam("limit") @DefaultValue("20") @Parameter(schema = @Schema(type = SchemaType.INTEGER,
                    minimum = "1", maximum = "100")) String limit) {
        return caller.require(Permission.READ).chain(c -> {
            CatalogKind catalog = Arrays.stream(CatalogKind.values()).filter(k -> k.route().equals(name)).findFirst()
                .orElseThrow(() -> new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND, "NOT_FOUND", "The catalog was not found."));
            return service.list(catalog, rawDate == null ? service.today() : parseDate(rawDate),
                    cursor == null ? null : HttpInputs.uuid(cursor,"cursor"), HttpInputs.integer(limit,"limit"))
                    .map(page -> page.map(EntryView::from));
        });
    }

    private static LocalDate parseDate(String input) {
        try {
            if (!input.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException();
            return LocalDate.parse(input);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED, "MALFORMED_REQUEST", "effectiveOn must be an ISO date (YYYY-MM-DD).");
        }
    }
}
