package com.astudillo.billing.shared.application;

import java.util.List;
import java.util.Objects;

/** A safe, explicit application failure. Never wrap infrastructure error messages here. */
public final class UseCaseFailure extends RuntimeException {
    public enum Kind { MALFORMED, PAYLOAD_TOO_LARGE, VALIDATION, UNAUTHENTICATED, FORBIDDEN, NOT_FOUND, CONFLICT, UNAVAILABLE }

    public record FieldError(String field, String message) {
        public FieldError {
            Objects.requireNonNull(field);
            Objects.requireNonNull(message);
        }
    }

    private final Kind kind;
    private final String code;
    private final List<FieldError> errors;

    public UseCaseFailure(Kind kind, String code, String detail) {
        this(kind, code, detail, List.of());
    }

    public UseCaseFailure(Kind kind, String code, String detail, List<FieldError> errors) {
        super(Objects.requireNonNull(detail));
        this.kind = Objects.requireNonNull(kind);
        this.code = Objects.requireNonNull(code);
        this.errors = List.copyOf(errors);
    }

    public Kind kind() { return kind; }
    public String code() { return code; }
    public List<FieldError> errors() { return errors; }

    public static UseCaseFailure invalid(String field, String message) {
        return new UseCaseFailure(Kind.VALIDATION, "VALIDATION_FAILED",
                "One or more fields are invalid.", List.of(new FieldError(field, message)));
    }
}
