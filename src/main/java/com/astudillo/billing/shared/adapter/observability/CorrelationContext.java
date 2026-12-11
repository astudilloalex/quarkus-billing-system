package com.astudillo.billing.shared.adapter.observability;

import io.smallrye.common.vertx.VertxContext;
import io.vertx.core.Context;
import io.vertx.core.Vertx;
import io.smallrye.mutiny.Uni;
import java.util.UUID;
import java.util.function.Supplier;

/** Opaque IDs on a duplicated Vert.x context, never on a shared event-loop context. */
public final class CorrelationContext {
    public static final String HEADER="X-Correlation-Id";
    private static final String KEY=CorrelationContext.class.getName()+".id";
    private static final String JOB=CorrelationContext.class.getName()+".job";
    private CorrelationContext(){}
    private static Context local(){
        var ctx=Vertx.currentContext();return ctx!=null&&VertxContext.isDuplicatedContext(ctx)?ctx:null;
    }
    public static UUID current(){
        var ctx=local();
        if(ctx==null)return UUID.randomUUID();
        UUID id=ctx.getLocal(KEY);
        if(id==null){id=UUID.randomUUID();ctx.putLocal(KEY,id);}
        return id;
    }
    public static void assign(UUID id){var ctx=local();if(ctx!=null)ctx.putLocal(KEY,id);}
    public static UUID job(){var ctx=local();return ctx==null?null:ctx.getLocal(JOB);}
    public static <T> Uni<T> duringJob(UUID correlation,UUID job,Supplier<Uni<T>> work){
        return Uni.createFrom().deferred(()->{
            var ctx=local();
            if(ctx==null)return work.get();
            UUID previous=ctx.getLocal(KEY),previousJob=ctx.getLocal(JOB);
            ctx.putLocal(KEY,correlation);ctx.putLocal(JOB,job);
            return Uni.createFrom().<T>deferred(()->work.get()).eventually(()->{
                if(previous==null)ctx.removeLocal(KEY);else ctx.putLocal(KEY,previous);
                if(previousJob==null)ctx.removeLocal(JOB);else ctx.putLocal(JOB,previousJob);
            });
        });
    }
}
