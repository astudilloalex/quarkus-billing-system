package com.astudillo.billing.shared.adapter.http;

import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jboss.logging.Logger;

@Provider
public class UnexpectedFailureMapper implements ExceptionMapper<Exception> {
    private static final Logger LOG = Logger.getLogger(UnexpectedFailureMapper.class);
    @Context UriInfo uri;

    @Override
    public Response toResponse(Exception failure) {
        // Do not log raw exception text: it may include sensitive request/database values.
        LOG.errorf("Unhandled HTTP failure (%s)", failure.getClass().getName());
        return ProblemResponses.unexpected(uri);
    }
}
