package com.astudillo.billing.tenant.adapter.oidc;

import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.tenant.application.CallerContext;
import com.astudillo.billing.tenant.application.TenantAccess;
import io.quarkus.security.identity.SecurityIdentity;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.RequestScoped;
import org.eclipse.microprofile.jwt.JsonWebToken;
import java.time.Instant;

/** The HTTP adapter reads claims from Quarkus's verified identity, never request input. */
@RequestScoped
public class OidcCaller {
    private final SecurityIdentity identity;
    private final TenantAccess access;

    public OidcCaller(SecurityIdentity identity, TenantAccess access) {
        this.identity = identity;
        this.access = access;
    }

    /** Verified JWT expiry, never the value of an untrusted request parameter. */
    public Instant expiresAt() {
        if(identity.isAnonymous()||!(identity.getPrincipal() instanceof JsonWebToken token)||token.getExpirationTime()<=0)
            throw new UseCaseFailure(UseCaseFailure.Kind.UNAUTHENTICATED,"UNAUTHENTICATED","Authentication is required.");
        return Instant.ofEpochSecond(token.getExpirationTime());
    }

    public Uni<CallerContext> require(CallerContext.Permission permission) {
        if (identity.isAnonymous()) {
            return Uni.createFrom().failure(new UseCaseFailure(UseCaseFailure.Kind.UNAUTHENTICATED,
                    "UNAUTHENTICATED", "Authentication is required."));
        }
        if (!(identity.getPrincipal() instanceof JsonWebToken token)) {
            return Uni.createFrom().failure(new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,
                    "TENANT_ACCESS_DENIED", "An active tenant identity is required."));
        }
        Object claim = token.getClaim("tenant_id");
        return access.resolve(token.getSubject(), claim instanceof String s ? s : null,
                identity.getRoles(), permission);
    }
}
