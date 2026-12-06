package com.astudillo.billing.shared.adapter.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** RFC 9457 representation; the request body and exception text are never echoed. */
public record Problem(String type, String title, int status, String detail,
                      String instance, String code,
                      @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldError> errors) {
    public record FieldError(String field, String message) {}
}
