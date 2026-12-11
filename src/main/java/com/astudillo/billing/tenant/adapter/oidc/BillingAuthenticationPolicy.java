package com.astudillo.billing.tenant.adapter.oidc;

import io.quarkus.security.UnauthorizedException;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.vertx.http.runtime.security.HttpSecurityPolicy;
import io.smallrye.mutiny.Uni;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;

/** Require the framework-verified identity, routing a missing identity to the shared problem handler. */
@ApplicationScoped
public class BillingAuthenticationPolicy implements HttpSecurityPolicy {
    @Override
    public String name() { return "billing-authenticated"; }

    @Override
    public Uni<CheckResult> checkPermission(RoutingContext request, Uni<SecurityIdentity> identity,
                                            AuthorizationRequestContext context) {
        return identity.flatMap(verified -> verified.isAnonymous()
                ? Uni.createFrom().failure(new UnauthorizedException())
                : Uni.createFrom().item(CheckResult.PERMIT));
    }
}
