package com.astudillo.billing.shared.adapter.http;

import com.astudillo.billing.shared.application.UseCaseFailure;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class UseCaseFailureMapper implements ExceptionMapper<UseCaseFailure> {
    @Context UriInfo uri;

    @Override
    public Response toResponse(UseCaseFailure failure) {
        return ProblemResponses.application(failure, uri);
    }
}
