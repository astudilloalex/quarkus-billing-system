package com.astudillo.billing.tenant.adapter.persistence;

import com.astudillo.billing.tenant.application.TenantRegistry;
import com.astudillo.billing.tenant.domain.Tenant;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.vertx.RunOnVertxContext;
import io.quarkus.test.vertx.UniAsserter;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class TenantRegistryTest {
    @Inject TenantRegistry registry;

    @Test
    @RunOnVertxContext
    void writesAndReadsThroughReactiveRegistry(UniAsserter asserter) {
        Tenant tenant = new Tenant(UUID.randomUUID(), "Synthetic reactive tenant", true);
        asserter.assertEquals(() -> registry.addTenant(tenant), tenant);
        asserter.assertEquals(() -> registry.findTenant(tenant.id()), Optional.of(tenant));
        asserter.assertTrue(() -> registry.findTenant(UUID.randomUUID()).map(Optional::isEmpty));
    }

    @Test
    @RunOnVertxContext
    void inactiveTenantRetainsStatus(UniAsserter asserter) {
        Tenant tenant = new Tenant(UUID.randomUUID(), "Inactive fixture", false);
        asserter.assertEquals(() -> registry.addTenant(tenant), tenant);
        asserter.assertEquals(() -> registry.findTenant(tenant.id()), Optional.of(tenant));
    }
}
