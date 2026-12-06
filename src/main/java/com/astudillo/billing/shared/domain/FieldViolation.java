package com.astudillo.billing.shared.domain;

/** A domain invariant violation with a safe English field name and explanation. */
public final class FieldViolation extends IllegalArgumentException {
    private final String field;

    public FieldViolation(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() { return field; }
}
