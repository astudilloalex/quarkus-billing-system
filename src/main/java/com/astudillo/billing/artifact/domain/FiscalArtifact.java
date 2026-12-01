package com.astudillo.billing.artifact.domain;

public record FiscalArtifact(ArtifactMetadata metadata, byte[] bytes) {
    public FiscalArtifact { bytes=bytes.clone(); }
    @Override public byte[] bytes() { return bytes.clone(); }
}
