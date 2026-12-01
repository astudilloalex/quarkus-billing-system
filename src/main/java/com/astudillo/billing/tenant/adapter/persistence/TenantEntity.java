package com.astudillo.billing.tenant.adapter.persistence;

import com.astudillo.billing.tenant.domain.Tenant;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "tenants", schema = "billing")
public class TenantEntity {
    @Id
    public UUID id;
    @Column(name = "display_name", nullable = false)
    public String displayName;
    @Column(nullable = false)
    public boolean active;

    protected TenantEntity() {}

    TenantEntity(Tenant tenant) {
        this.id = tenant.id();
        this.displayName = tenant.displayName();
        this.active = tenant.active();
    }

    Tenant toDomain() {
        return new Tenant(id, displayName, active);
    }
}
