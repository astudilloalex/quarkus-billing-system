package com.astudillo.billing.shared.adapter.observability;

import com.astudillo.billing.shared.application.CorrelationProvider;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;
import java.util.function.Supplier;

@ApplicationScoped
public class VertxCorrelationProvider implements CorrelationProvider {
    @Override public UUID current(){return CorrelationContext.current();}
    @Override public <T> Uni<T> duringJob(UUID correlation,UUID job,Supplier<Uni<T>> work){
        return CorrelationContext.duringJob(correlation,job,work);
    }
}
