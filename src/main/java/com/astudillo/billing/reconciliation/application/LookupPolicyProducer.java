package com.astudillo.billing.reconciliation.application;

import com.astudillo.billing.reconciliation.domain.LookupPolicy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.time.Duration;

@ApplicationScoped
public class LookupPolicyProducer {
    @Produces
    public LookupPolicy policy(
            @ConfigProperty(name="billing.authorization.max-attempts") int maxAttempts,
            @ConfigProperty(name="billing.authorization.max-elapsed") Duration maxElapsed,
            @ConfigProperty(name="billing.authorization.initial-delay") Duration initialDelay,
            @ConfigProperty(name="billing.authorization.max-delay") Duration maxDelay){
        return new LookupPolicy(maxAttempts,maxElapsed,initialDelay,maxDelay);
    }
}
