package com.astudillo.billing.shared.adapter.http;

import com.astudillo.billing.shared.application.KeysetPage;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.RecordStatus;
import java.util.UUID;

public record ListInputs(UUID cursor, int limit, RecordStatus status) {
    public static ListInputs parse(String cursor, String limit, String status) {
        int count = HttpInputs.integer(limit, "limit");
        KeysetPage.validateLimit(count);
        RecordStatus decoded;
        try { decoded = RecordStatus.valueOf(status); }
        catch (IllegalArgumentException | NullPointerException failure) {
            throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED, "MALFORMED_REQUEST",
                    "Status must be ACTIVE or INACTIVE.");
        }
        return new ListInputs(cursor == null ? null : HttpInputs.uuid(cursor, "cursor"), count, decoded);
    }
}
