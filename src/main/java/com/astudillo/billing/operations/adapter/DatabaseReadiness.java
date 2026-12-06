package com.astudillo.billing.operations.adapter;

import io.smallrye.health.api.AsyncHealthCheck;
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.pgclient.PgPool;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.health.*;
import java.time.Duration;

@Readiness @ApplicationScoped
public class DatabaseReadiness implements AsyncHealthCheck {
    private static final String NAME="billing-runtime-postgresql";
    private final PgPool pool;
    public DatabaseReadiness(PgPool pool){this.pool=pool;}
    @Override public Uni<HealthCheckResponse> call(){
        return pool.query("select 1").execute().ifNoItem().after(Duration.ofSeconds(2)).fail()
                .map(ignored->HealthCheckResponse.up(NAME)).onFailure().recoverWithItem(HealthCheckResponse.down(NAME));
    }
}
