package com.astudillo.billing.certificate.domain;

import java.time.Instant;
import java.util.UUID;

public record CertificateMetadata(UUID id, UUID issuerId, boolean active, String subject, String serialNumber,
                                  Instant validFrom, Instant validUntil, String sha256Fingerprint) {}
