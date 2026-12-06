package com.astudillo.billing.shared.adapter.http;

import com.astudillo.billing.shared.application.UseCaseFailure;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;

final class ProblemResponses {
    static final String MEDIA_TYPE = "application/problem+json";

    private ProblemResponses() {}

    static Response application(UseCaseFailure failure, UriInfo uri) {
        int status = switch (failure.kind()) {
            case MALFORMED -> 400;
            case PAYLOAD_TOO_LARGE -> 413;
            case VALIDATION -> 422;
            case UNAUTHENTICATED -> 401;
            case FORBIDDEN -> 403;
            case NOT_FOUND -> 404;
            case CONFLICT -> 409;
            case UNAVAILABLE -> 503;
        };
        var errors = failure.errors().stream()
                .map(field -> new Problem.FieldError(field.field(), field.message()))
                .toList();
        return builder(status, failure.code(), failure.getMessage(), uri, errors).build();
    }

    static Response malformed(UriInfo uri) {
        return builder(400, "MALFORMED_REQUEST", "The request is malformed.", uri, List.of()).build();
    }

    static Response unexpected(UriInfo uri) {
        return builder(500, "INTERNAL_ERROR", "An unexpected error occurred.", uri, List.of()).build();
    }

    static Response framework(Response original, UriInfo uri) {
        int status = original.getStatus();
        if (status >= 500) return unexpected(uri);
        String code = switch (status) {
            case 400 -> "MALFORMED_REQUEST";
            case 401 -> "UNAUTHENTICATED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 413 -> "PAYLOAD_TOO_LARGE";
            case 422 -> "VALIDATION_FAILED";
            default -> "HTTP_" + status;
        };
        String detail = switch (status) {
            case 400 -> "The request is malformed.";
            case 401 -> "Authentication is required.";
            case 403 -> "You do not have permission for this operation.";
            case 404 -> "The resource was not found.";
            case 409 -> "The request conflicts with the current state.";
            case 413 -> "The payload exceeds the configured size limit.";
            case 422 -> "One or more fields are invalid.";
            default -> "The request could not be completed.";
        };
        var response = builder(status, code, detail, uri, List.of());
        // Preserve protocol-required headers, not the original response body.
        for (String name : List.of("WWW-Authenticate", "Allow", "Retry-After")) {
            var values = original.getHeaders().get(name);
            if (values != null && !values.isEmpty()) {
                if (status == 401 && name.equals("WWW-Authenticate"))
                    response.header(name, null); // replace the default challenge below
                values.forEach(value -> response.header(name, value));
            }
        }
        return response.build();
    }

    private static Response.ResponseBuilder builder(int status, String code, String detail,
                                                     UriInfo uri, List<Problem.FieldError> errors) {
        var known = Response.Status.fromStatusCode(status);
        String title = status == 422 ? "Unprocessable Content" :
                known == null ? "Request Failed" : known.getReasonPhrase();
        // URI path only: query parameters can carry personal or confidential data.
        String instance = uri.getRequestUri().getRawPath();
        var response = Response.status(status).type(MEDIA_TYPE)
                .entity(new Problem("about:blank", title, status, detail, instance, code, errors));
        if (status == 401) response.header("WWW-Authenticate", "Bearer");
        return response;
    }
}
