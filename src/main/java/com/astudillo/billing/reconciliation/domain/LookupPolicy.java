package com.astudillo.billing.reconciliation.domain;

import java.time.*;
import java.util.Optional;
import static com.astudillo.billing.reconciliation.domain.LookupProgress.Outcome.*;

/** Count claims conservatively, including attempts interrupted by process loss. */
public record LookupPolicy(int maxAttempts,Duration maxElapsed,Duration initialDelay,Duration maxDelay) {
    public LookupPolicy {
        if(maxAttempts<1 || maxElapsed.isNegative() || maxElapsed.isZero() ||
                initialDelay.isNegative() || initialDelay.isZero() || maxDelay.compareTo(initialDelay)<0)
            throw new IllegalArgumentException("Invalid authorization lookup policy.");
    }
    /** Before a call, allow the current claim if its attempt number is within the limit. */
    public Optional<LookupProgress.Outcome> beforeCall(LookupProgress progress,Instant now) {
        return limit(progress,now,progress.attemptCount()>maxAttempts);
    }
    /** After an inconclusive call, allow another attempt only if one remains. */
    public Optional<LookupProgress.Outcome> afterCall(LookupProgress progress,Instant now) {
        return limit(progress,now,progress.attemptCount()>=maxAttempts);
    }
    private Optional<LookupProgress.Outcome> limit(LookupProgress progress,Instant now,boolean attemptsExhausted) {
        if(!now.isBefore(progress.startedAt().plus(maxElapsed)))return Optional.of(ELAPSED_LIMIT);
        return attemptsExhausted?Optional.of(ATTEMPT_LIMIT):Optional.empty();
    }
    public Instant nextDue(LookupProgress progress,Instant now) {
        Duration delay=initialDelay;
        for(int i=1;i<progress.attemptCount()&&delay.compareTo(maxDelay)<0;i++)
            delay=delay.compareTo(maxDelay.dividedBy(2))>0?maxDelay:delay.multipliedBy(2);
        var next=now.plus(delay);
        var deadline=progress.startedAt().plus(maxElapsed);
        return next.isBefore(deadline)?next:deadline;
    }
}
