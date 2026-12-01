package com.astudillo.billing.shared.application;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.time.Clock;

public class ClockProducer {
    @Produces @Singleton
    Clock systemClock() { return Clock.systemUTC(); }
}
