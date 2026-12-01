package com.astudillo.billing.shared.adapter.http;

import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

/** Overrides the framework's mismatch response, which otherwise is not RFC 9457. */
@Provider
@Priority(Priorities.USER - 100)
public class MismatchedJsonMapper implements ExceptionMapper<MismatchedInputException> {
    @Context UriInfo uri;

    @Override
    public Response toResponse(MismatchedInputException failure) {
        return ProblemResponses.malformed(uri);
    }
}
