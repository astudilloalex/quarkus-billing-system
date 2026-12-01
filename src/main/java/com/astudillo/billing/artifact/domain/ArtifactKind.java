package com.astudillo.billing.artifact.domain;

public enum ArtifactKind {
    UNSIGNED_XML("application/xml"), SIGNED_XML("application/xml"),
    AUTHORIZED_XML("application/xml"), RIDE_PDF("application/pdf");

    private final String mediaType;
    ArtifactKind(String mediaType) { this.mediaType=mediaType; }
    public String mediaType() { return mediaType; }
}
