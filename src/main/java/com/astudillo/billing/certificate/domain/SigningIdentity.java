package com.astudillo.billing.certificate.domain;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.UUID;

/** Internal signing material; never a REST response or log value. */
public record SigningIdentity(UUID certificateId, PrivateKey privateKey, X509Certificate certificate) {
    @Override public String toString() { return "SigningIdentity[certificateId=" + certificateId + ", material=redacted]"; }
}
