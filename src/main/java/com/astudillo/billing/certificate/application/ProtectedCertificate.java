package com.astudillo.billing.certificate.application;

import com.astudillo.billing.certificate.domain.CertificateMetadata;
import java.util.UUID;

public record ProtectedCertificate(UUID tenantId, CertificateMetadata metadata, byte[] nonce, byte[] ciphertext) {
    public ProtectedCertificate { nonce = nonce.clone(); ciphertext = ciphertext.clone(); }
    @Override public byte[] nonce() { return nonce.clone(); }
    @Override public byte[] ciphertext() { return ciphertext.clone(); }
    @Override public String toString() { return "ProtectedCertificate[id=" + metadata.id() + ", material=redacted]"; }
}
