package com.astudillo.billing.certificate.application;

import com.astudillo.billing.certificate.domain.CertificateMetadata;
import io.smallrye.mutiny.Uni;
import java.util.*;

public interface CertificateRepository {
    Uni<CertificateMetadata> replace(ProtectedCertificate certificate);
    Uni<List<CertificateMetadata>> list(UUID tenant, UUID issuer);
    Uni<Optional<CertificateMetadata>> find(UUID tenant, UUID issuer, UUID certificate);
    Uni<Boolean> deactivate(UUID tenant, UUID issuer, UUID certificate);
    Uni<Optional<ProtectedCertificate>> active(UUID tenant, UUID issuer);
    /** Resolve only the selected active version within its issuer/tenant. */
    Uni<Optional<ProtectedCertificate>> activeVersion(UUID tenant,UUID issuer,UUID certificate);
}
