package com.astudillo.billing.tenant.application;

import com.astudillo.billing.shared.application.UseCaseFailure;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Set;
import java.util.UUID;

@ApplicationScoped
public class TenantAccess {
    private final TenantRegistry registry;

    public TenantAccess(TenantRegistry registry) {
        this.registry = registry;
    }

    public Uni<CallerContext> resolve(String subject, String tenantClaim, Set<String> roles,
                                      CallerContext.Permission permission) {
        UUID tenantId;
        try {
            if (subject == null || subject.isBlank()) return denied();
            tenantId = UUID.fromString(tenantClaim);
            if (!tenantId.toString().equalsIgnoreCase(tenantClaim)) return denied();
        } catch (IllegalArgumentException | NullPointerException failure) {
            return denied();
        }

        var caller = new CallerContext(tenantId, subject, roles);
        if (!caller.permits(permission)) {
            return Uni.createFrom().failure(new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,
                    "FORBIDDEN", "You do not have permission for this operation."));
        }
        return registry.findTenant(tenantId).flatMap(tenant ->
                tenant.filter(t -> t.active()).isPresent() ? Uni.createFrom().item(caller) : denied());
    }

    private static Uni<CallerContext> denied() {
        return Uni.createFrom().failure(new UseCaseFailure(UseCaseFailure.Kind.FORBIDDEN,
                "TENANT_ACCESS_DENIED", "An active tenant identity is required."));
    }
}
