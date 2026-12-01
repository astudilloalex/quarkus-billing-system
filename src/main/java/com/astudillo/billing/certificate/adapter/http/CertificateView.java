package com.astudillo.billing.certificate.adapter.http;

import com.astudillo.billing.certificate.domain.CertificateMetadata;
import java.time.Instant;
import java.util.UUID;

public record CertificateView(UUID id, UUID issuerId, boolean active, String subject, String serialNumber,
                              Instant validFrom, Instant validUntil, String sha256Fingerprint) {
    static CertificateView from(CertificateMetadata m) {
        return new CertificateView(m.id(), m.issuerId(), m.active(), m.subject(), m.serialNumber(),
                m.validFrom(), m.validUntil(), m.sha256Fingerprint());
    }
}
