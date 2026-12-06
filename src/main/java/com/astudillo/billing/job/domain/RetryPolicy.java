package com.astudillo.billing.job.domain;

import java.time.*;

public record RetryPolicy(int maxFailures,Duration initialBackoff,Duration maxBackoff) {
    public RetryPolicy {
        if(maxFailures<1 || initialBackoff.isZero() || initialBackoff.isNegative() || maxBackoff.compareTo(initialBackoff)<0)
            throw new IllegalArgumentException("Invalid job retry configuration.");
    }

    public Duration backoff(int failures) {
        if(failures<1) throw new IllegalArgumentException("Invalid failure count.");
        Duration delay=initialBackoff;
        for(int i=1;i<failures && delay.compareTo(maxBackoff)<0;i++)
            delay=delay.compareTo(maxBackoff.dividedBy(2))>0?maxBackoff:delay.multipliedBy(2);
        return delay;
    }
}
