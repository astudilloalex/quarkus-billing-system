package com.astudillo.billing.shared.adapter.http;

import com.astudillo.billing.shared.application.UseCaseFailure;
import java.util.UUID;

public final class HttpInputs {
    private HttpInputs() {}

    /** Parse explicitly to distinguish malformed path/query UUIDs from missing resources. */
    public static UUID uuid(String value, String field) {
        try {
            UUID result = UUID.fromString(value);
            if (!result.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
            return result;
        } catch (IllegalArgumentException | NullPointerException failure) {
            throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED, "MALFORMED_REQUEST",
                    field + " must be a UUID.");
        }
    }

    public static int integer(String value, String field) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException failure) {
            throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED, "MALFORMED_REQUEST",
                    field + " must be an integer.");
        }
    }
}
