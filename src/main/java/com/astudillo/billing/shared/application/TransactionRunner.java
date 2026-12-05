package com.astudillo.billing.shared.application;

import io.smallrye.mutiny.Uni;
import java.util.function.Supplier;

/** Application transaction boundary without exposing the persistence implementation. */
public interface TransactionRunner {
    <T> Uni<T> inTransaction(Supplier<Uni<T>> work);
}
