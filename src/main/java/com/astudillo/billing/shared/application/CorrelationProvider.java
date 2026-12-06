package com.astudillo.billing.shared.application;

import io.smallrye.mutiny.Uni;
import java.util.UUID;
import java.util.function.Supplier;

public interface CorrelationProvider {
    UUID current();
    <T> Uni<T> duringJob(UUID correlation,UUID job,Supplier<Uni<T>> work);
    static CorrelationProvider isolated(){
        return new CorrelationProvider(){
            @Override public UUID current(){return UUID.randomUUID();}
            @Override public <T> Uni<T> duringJob(UUID correlation,UUID job,Supplier<Uni<T>> work){return Uni.createFrom().<T>deferred(()->work.get());}
        };
    }
}
