package com.astudillo.billing.tenant.application;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Tenant identity derived exclusively from a verified bearer token. */
public record CallerContext(UUID tenantId, String subject, Set<String> roles) {
    public CallerContext {
        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(subject);
        roles = Set.copyOf(roles);
    }

    public enum Permission { READ, COMMAND, CONFIGURE }

    public boolean permits(Permission permission) {
        if (roles.contains("billing-admin")) return true;
        if (permission == Permission.CONFIGURE) return false;
        if (roles.contains("billing-writer")) return true;
        return permission == Permission.READ && roles.contains("billing-reader");
    }
}
