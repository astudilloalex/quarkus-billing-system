package com.astudillo.billing.operations.adapter;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.health.*;

@Liveness @ApplicationScoped
public class ProcessLiveness implements HealthCheck {
    @Override public HealthCheckResponse call(){return HealthCheckResponse.up("billing-process");}
}
