package com.astudillo.billing.shared.adapter.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
@Priority(Priorities.USER - 100)
public class MalformedJsonMapper implements ExceptionMapper<JsonProcessingException> {
    @Context UriInfo uri;

    @Override
    public Response toResponse(JsonProcessingException failure) {
        return ProblemResponses.malformed(uri);
    }
}
