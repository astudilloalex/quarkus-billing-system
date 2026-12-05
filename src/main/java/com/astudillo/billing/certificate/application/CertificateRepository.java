package com.astudillo.billing.certificate.application;

import com.astudillo.billing.certificate.domain.CertificateMetadata;
import io.smallrye.mutiny.Uni;
import java.util.*;

public interface CertificateRepository {
    record Replacement(CertificateMetadata active,List<UUID> deactivated){public Replacement{deactivated=List.copyOf(deactivated);}}
    Uni<Replacement> replaceAndReport(ProtectedCertificate certificate);
    default Uni<CertificateMetadata> replace(ProtectedCertificate certificate){return replaceAndReport(certificate).map(Replacement::active);}
    Uni<List<CertificateMetadata>> list(UUID tenant, UUID issuer);
    Uni<Optional<CertificateMetadata>> find(UUID tenant, UUID issuer, UUID certificate);
    record Deactivation(boolean found,boolean changed){}
    Uni<Deactivation> deactivateAndReport(UUID tenant,UUID issuer,UUID certificate);
    default Uni<Boolean> deactivate(UUID tenant,UUID issuer,UUID certificate){return deactivateAndReport(tenant,issuer,certificate).map(Deactivation::found);}
    Uni<Optional<ProtectedCertificate>> active(UUID tenant, UUID issuer);
    /** Resolve only the selected active version within its issuer/tenant. */
    Uni<Optional<ProtectedCertificate>> activeVersion(UUID tenant,UUID issuer,UUID certificate);
}
