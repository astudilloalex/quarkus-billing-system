package com.astudillo.billing.shared.application;

/** PATCH distinguishes an absent member from an explicit null. */
public record Change<T>(boolean supplied, T value) {
    public static <T> Change<T> absent() { return new Change<>(false, null); }
    public static <T> Change<T> supplied(T value) { return new Change<>(true, value); }
    public T orElse(T original) { return supplied ? value : original; }
}
