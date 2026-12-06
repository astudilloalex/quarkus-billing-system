package com.astudillo.billing.shared.adapter.persistence;

import com.astudillo.billing.shared.application.TransactionRunner;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.function.Supplier;

@ApplicationScoped
public class PanacheTransactions implements TransactionRunner {
    @Override public <T> Uni<T> inTransaction(Supplier<Uni<T>> work){return Panache.withTransaction(work);}
}
