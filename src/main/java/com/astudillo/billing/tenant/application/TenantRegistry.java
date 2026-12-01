package com.astudillo.billing.tenant.application;

import com.astudillo.billing.tenant.domain.Tenant;
import io.smallrye.mutiny.Uni;
import java.util.Optional;
import java.util.UUID;

public interface TenantRegistry {
    Uni<Optional<Tenant>> findTenant(UUID id);
    Uni<Tenant> addTenant(Tenant tenant);
}
