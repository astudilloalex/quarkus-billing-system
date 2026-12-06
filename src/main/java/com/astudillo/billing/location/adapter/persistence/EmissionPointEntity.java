package com.astudillo.billing.location.adapter.persistence;

import com.astudillo.billing.location.domain.EmissionPoint;
import com.astudillo.billing.shared.domain.RecordStatus;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "emission_points", schema = "billing")
public class EmissionPointEntity {
    @Id public UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) public UUID tenantId;
    @Column(name = "establishment_id", nullable = false, updatable = false) public UUID establishmentId;
    @Column(nullable = false, length = 3, updatable = false) public String code;
    @Column(nullable = true, length = 100) public String description;
    @Enumerated(EnumType.STRING) @Column(nullable = false) public RecordStatus status;
    @Column(name = "created_at", nullable = false, updatable = false) public Instant createdAt;
    @Column(name = "updated_at", nullable = false) public Instant updatedAt;

    protected EmissionPointEntity() {}
    EmissionPointEntity(EmissionPoint item) {
        id = item.id(); tenantId = item.tenantId(); establishmentId = item.establishmentId();
        code = item.code(); createdAt = item.createdAt(); apply(item);
    }
    void apply(EmissionPoint item) {
        description = item.description(); status = item.status(); updatedAt = item.updatedAt();
    }
    EmissionPoint toDomain() {
        return new EmissionPoint(id, tenantId, establishmentId, code, description, status, createdAt, updatedAt);
    }
}
