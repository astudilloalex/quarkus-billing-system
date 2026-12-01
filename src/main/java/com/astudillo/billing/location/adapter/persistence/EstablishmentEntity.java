package com.astudillo.billing.location.adapter.persistence;

import com.astudillo.billing.location.domain.Establishment;
import com.astudillo.billing.shared.domain.RecordStatus;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "establishments", schema = "billing")
public class EstablishmentEntity {
    @Id public UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) public UUID tenantId;
    @Column(name = "issuer_id", nullable = false, updatable = false) public UUID issuerId;
    @Column(nullable = false, length = 3, updatable = false) public String code;
    @Column(nullable = false) public String address;
    @Enumerated(EnumType.STRING) @Column(nullable = false) public RecordStatus status;
    @Column(name = "created_at", nullable = false, updatable = false) public Instant createdAt;
    @Column(name = "updated_at", nullable = false) public Instant updatedAt;

    protected EstablishmentEntity() {}
    EstablishmentEntity(Establishment item) {
        id = item.id(); tenantId = item.tenantId(); issuerId = item.issuerId();
        code = item.code(); createdAt = item.createdAt(); apply(item);
    }
    void apply(Establishment item) {
        address = item.address(); status = item.status(); updatedAt = item.updatedAt();
    }
    Establishment toDomain() {
        return new Establishment(id, tenantId, issuerId, code, address, status, createdAt, updatedAt);
    }
}
