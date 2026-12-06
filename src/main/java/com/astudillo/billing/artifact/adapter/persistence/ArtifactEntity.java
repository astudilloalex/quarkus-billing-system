package com.astudillo.billing.artifact.adapter.persistence;

import com.astudillo.billing.artifact.domain.*;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="fiscal_artifacts",schema="billing")
public class ArtifactEntity {
    @Id public UUID id;
    @Column(name="tenant_id",updatable=false) public UUID tenantId;
    @Column(name="document_id",updatable=false) public UUID documentId;
    @Enumerated(EnumType.STRING) @Column(updatable=false) public ArtifactKind kind;
    @Column(name="media_type",updatable=false) public String mediaType;
    @Column(name="byte_length",updatable=false) public long byteLength;
    @Column(updatable=false) public String sha256;
    @Column(name="created_at",updatable=false) public Instant createdAt;
    @Column(updatable=false) public byte[] content;

    ArtifactMetadata metadata() { return new ArtifactMetadata(id,tenantId,documentId,kind,mediaType,byteLength,sha256,createdAt); }
}
