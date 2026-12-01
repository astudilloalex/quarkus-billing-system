package com.astudillo.billing.location.domain;

import com.astudillo.billing.shared.domain.FieldViolation;
import com.astudillo.billing.shared.domain.RecordStatus;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Establishment(UUID id, UUID tenantId, UUID issuerId, String code, String address,
                            RecordStatus status, Instant createdAt, Instant updatedAt) {
    public Establishment {
        Objects.requireNonNull(id); Objects.requireNonNull(tenantId); Objects.requireNonNull(issuerId);
        Objects.requireNonNull(status); Objects.requireNonNull(createdAt); Objects.requireNonNull(updatedAt);
        validateCode(code);
        if (address == null || address.isBlank()) throw new FieldViolation("address", "Address is required.");
    }

    static void validateCode(String code) {
        if (code == null || !code.matches("[0-9]{3}"))
            throw new FieldViolation("code", "Code must contain exactly three ASCII digits.");
    }
}
