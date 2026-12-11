package com.astudillo.billing.shared.adapter.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.ForbiddenException;
import io.quarkus.security.UnauthorizedException;
import io.vertx.ext.web.Router;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import java.util.List;

/** Formats HTTP-layer security failures without replacing Quarkus's authentication mechanism. */
@ApplicationScoped
public class SecurityProblemHandler {
    private final ObjectMapper mapper;

    public SecurityProblemHandler(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    void register(@Observes Router router) {
        router.route().failureHandler(context -> {
            String path = context.request().path();
            if (!(path.equals("/api/v1") || path.startsWith("/api/v1/"))
                    || context.response().ended()) {
                context.next();
                return;
            }
            Throwable failure = context.failure();
            int status = failure instanceof AuthenticationFailedException || failure instanceof UnauthorizedException
                    || context.statusCode() == 401 ? 401
                    : failure instanceof ForbiddenException || context.statusCode() == 403 ? 403 : 0;
            if (status == 0) {
                context.next();
                return;
            }
            boolean unauthenticated = status == 401;
            var problem = new Problem("about:blank", unauthenticated ? "Unauthorized" : "Forbidden",
                    status, unauthenticated ? "Authentication is required." : "You do not have permission for this operation.",
                    path, unauthenticated ? "UNAUTHENTICATED" : "FORBIDDEN", List.of());
            try {
                context.response().setStatusCode(status).putHeader("Content-Type", ProblemResponses.MEDIA_TYPE);
                if (unauthenticated && !context.response().headers().contains("WWW-Authenticate")) {
                    context.response().putHeader("WWW-Authenticate", "Bearer");
                }
                context.response().end(mapper.writeValueAsString(problem));
            } catch (JsonProcessingException impossible) {
                context.response().end();
            }
        });
    }
}
