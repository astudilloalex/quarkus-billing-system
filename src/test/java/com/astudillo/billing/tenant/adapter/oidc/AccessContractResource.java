package com.astudillo.billing.tenant.adapter.oidc;

import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.application.CallerContext;
import io.smallrye.mutiny.Uni;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.UUID;

@Path("/test-access")
@Produces(MediaType.APPLICATION_JSON)
public class AccessContractResource {
    private final OidcCaller caller;

    public AccessContractResource(OidcCaller caller) {
        this.caller = caller;
    }

    record CallerView(UUID tenantId, String subject) {
        static CallerView from(CallerContext caller) {
            return new CallerView(caller.tenantId(), caller.subject());
        }
    }
    public record AttemptedOverride(UUID tenantId) {}

    @GET @Path("/read")
    public Uni<CallerView> read() {
        return caller.require(CallerContext.Permission.READ).map(CallerView::from);
    }

    @POST @Path("/command") @Consumes(MediaType.APPLICATION_JSON)
    public Uni<CallerView> command(AttemptedOverride ignored) {
        return caller.require(CallerContext.Permission.COMMAND).map(CallerView::from);
    }

    @GET @Path("/configuration")
    public Uni<CallerView> configure() {
        return caller.require(CallerContext.Permission.CONFIGURE).map(CallerView::from);
    }

    @GET @Path("/tenant/{id}")
    public Uni<CallerView> scope(@PathParam("id") String id) {
        return caller.require(CallerContext.Permission.READ).map(context -> {
            if (!context.tenantId().equals(HttpInputs.uuid(id, "id"))) {
                throw new UseCaseFailure(UseCaseFailure.Kind.NOT_FOUND, "NOT_FOUND", "The resource was not found.");
            }
            return CallerView.from(context);
        });
    }
}
