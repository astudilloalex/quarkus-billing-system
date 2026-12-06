package com.astudillo.billing.signature.application;

/** Typed, sanitized local preparation failure, with no XML or credential material. */
public final class SigningFailure extends RuntimeException {
    public enum Kind { INVALID_XML, CREDENTIAL_UNAVAILABLE, SIGNING_ERROR }
    private final Kind kind;
    public SigningFailure(Kind kind,String detail){super(detail);this.kind=kind;}
    public Kind kind(){return kind;}
}
