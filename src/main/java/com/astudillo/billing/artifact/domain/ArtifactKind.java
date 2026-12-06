package com.astudillo.billing.artifact.domain;

public enum ArtifactKind {
    UNSIGNED_XML("application/xml"), SIGNED_XML("application/xml"),
    AUTHORIZED_XML("application/xml"), RIDE_PDF("application/pdf");

    private final String mediaType;
    ArtifactKind(String mediaType) { this.mediaType=mediaType; }
    public String mediaType() { return mediaType; }
    public String wireName(){return name().toLowerCase(java.util.Locale.ROOT).replace('_','-');}
    public String extension(){return this==RIDE_PDF?"pdf":"xml";}
    public static java.util.Optional<ArtifactKind> fromWireName(String value){
        return java.util.Arrays.stream(values()).filter(kind->kind.wireName().equals(value)).findFirst();
    }
}
