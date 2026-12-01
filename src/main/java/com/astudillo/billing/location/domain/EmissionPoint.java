package com.astudillo.billing.location.domain;

import com.astudillo.billing.shared.domain.FieldViolation;
import com.astudillo.billing.shared.domain.RecordStatus;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record EmissionPoint(UUID id, UUID tenantId, UUID establishmentId, String code, String description,
                            RecordStatus status, Instant createdAt, Instant updatedAt) {
    public EmissionPoint {
        Objects.requireNonNull(id); Objects.requireNonNull(tenantId); Objects.requireNonNull(establishmentId);
        Objects.requireNonNull(status); Objects.requireNonNull(createdAt); Objects.requireNonNull(updatedAt);
        Establishment.validateCode(code);
        if (description != null && description.codePointCount(0, description.length()) > 100)
            throw new FieldViolation("description", "Description must contain at most 100 characters.");
    }
}
