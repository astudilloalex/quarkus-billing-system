package com.astudillo.billing.artifact.domain;

import java.time.Instant;
import java.util.UUID;

public record ArtifactMetadata(UUID id,UUID tenantId,UUID documentId,ArtifactKind kind,
                               String mediaType,long byteLength,String sha256,Instant createdAt) {}
