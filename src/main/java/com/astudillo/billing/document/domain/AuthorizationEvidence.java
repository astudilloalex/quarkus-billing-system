package com.astudillo.billing.document.domain;

import java.time.OffsetDateTime;
import java.util.Objects;

public record AuthorizationEvidence(String number, OffsetDateTime date) {
    public AuthorizationEvidence {
        if(number==null || number.isBlank()) throw new IllegalArgumentException("Authorization number is required.");
        Objects.requireNonNull(date);
    }
}
