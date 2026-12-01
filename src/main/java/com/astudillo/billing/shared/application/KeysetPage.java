package com.astudillo.billing.shared.application;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

public record KeysetPage<T>(List<T> items, UUID nextCursor) {
    public KeysetPage { items = List.copyOf(items); }

    public static <T> KeysetPage<T> from(List<T> rows, int limit, Function<T, UUID> key) {
        boolean more = rows.size() > limit;
        List<T> items = rows.subList(0, Math.min(rows.size(), limit));
        return new KeysetPage<>(items, more ? key.apply(items.getLast()) : null);
    }

    public <R> KeysetPage<R> map(Function<T, R> mapper) {
        return new KeysetPage<>(items.stream().map(mapper).toList(), nextCursor);
    }

    public static void validateLimit(int limit) {
        if (limit < 1 || limit > 100) throw UseCaseFailure.invalid("limit", "Limit must be between 1 and 100.");
    }
}
