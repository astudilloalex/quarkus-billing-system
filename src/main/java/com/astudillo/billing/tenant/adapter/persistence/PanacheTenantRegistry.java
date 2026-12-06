package com.astudillo.billing.tenant.adapter.persistence;

import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.hibernate.reactive.panache.PanacheRepositoryBase;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class PanacheTenantRegistry implements PanacheRepositoryBase<TenantEntity, UUID>, TenantRegistry {
    @Override
    public Uni<Optional<Tenant>> findTenant(UUID id) {
        return Panache.withSession(() -> findById(id)
                .map(entity -> Optional.ofNullable(entity).map(TenantEntity::toDomain)));
    }

    @Override
    public Uni<Tenant> addTenant(Tenant tenant) {
        return Panache.withTransaction(() -> persist(new TenantEntity(tenant)).map(TenantEntity::toDomain));
    }
}
