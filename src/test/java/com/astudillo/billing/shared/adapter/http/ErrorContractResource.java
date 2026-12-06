package com.astudillo.billing.shared.adapter.http;

import com.astudillo.billing.shared.application.UseCaseFailure;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

@Path("/test-errors")
@Produces(MediaType.APPLICATION_JSON)
public class ErrorContractResource {
    public record Input(String legalName) {}

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Input validate(Input input) {
        if (input == null || input.legalName() == null || input.legalName().isBlank()) {
            throw UseCaseFailure.invalid("legalName", "Legal name is required.");
        }
        return input;
    }

    @GET
    @Path("/{id}")
    public String read(@PathParam("id") String id, @QueryParam("limit") @DefaultValue("10") String limit) {
        HttpInputs.uuid(id, "id");
        HttpInputs.integer(limit, "limit");
        return "{}";
    }

    @GET @Path("/unexpected")
    public Response unexpected() {
        throw new IllegalStateException("confidential internal exception");
    }

    @GET @Path("/authentication")
    public Response authentication() {
        throw new NotAuthorizedException("Bearer realm=\"billing\"");
    }
}
