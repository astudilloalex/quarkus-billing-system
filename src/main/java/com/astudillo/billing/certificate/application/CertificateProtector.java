package com.astudillo.billing.certificate.application;

import com.astudillo.billing.certificate.domain.SigningIdentity;
import io.smallrye.mutiny.Uni;
import java.util.UUID;

public interface CertificateProtector {
    Uni<ProtectedCertificate> protect(UUID tenant, UUID issuer, UUID version, byte[] archive, char[] password);
    Uni<SigningIdentity> unlock(ProtectedCertificate stored);
}
