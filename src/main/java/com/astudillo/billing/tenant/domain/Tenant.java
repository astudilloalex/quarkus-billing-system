package com.astudillo.billing.tenant.domain;

import java.util.Objects;
import java.util.UUID;

public record Tenant(UUID id, String displayName, boolean active) {
    public Tenant {
        Objects.requireNonNull(id);
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("Tenant display name is required.");
        }
    }
}
