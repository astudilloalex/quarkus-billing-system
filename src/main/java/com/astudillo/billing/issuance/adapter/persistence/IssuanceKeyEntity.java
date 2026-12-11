package com.astudillo.billing.issuance.adapter.persistence;

import com.astudillo.billing.issuance.application.IssuanceRepository.KeyRecord;
import com.astudillo.billing.shared.domain.DocumentType;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema="billing",name="issuance_keys")
public class IssuanceKeyEntity {
    @Id UUID id;
    @Column(name="tenant_id") UUID tenantId;
    @Column(name="issuer_id") UUID issuerId;
    @Enumerated(EnumType.STRING) @Column(name="document_type") DocumentType documentType;
    @Column(name="key_sha256") String keySha256;
    @Column(name="fingerprint_sha256") String fingerprintSha256;
    @Column(name="document_id") UUID documentId;
    @Column(name="created_at") Instant createdAt;

    public IssuanceKeyEntity(){}
    KeyRecord toRecord(){return new KeyRecord(documentId,fingerprintSha256);}
}
