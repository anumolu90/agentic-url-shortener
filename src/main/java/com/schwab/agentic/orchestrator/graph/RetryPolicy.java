package com.schwab.agentic.orchestrator.graph;

/** Bounded-retry configuration for a stage. */
public record RetryPolicy(int maxAttempts, long initialBackoffMillis, double backoffMultiplier) {

    public static RetryPolicy none() {
        return new RetryPolicy(1, 0, 1.0);
    }

    public static RetryPolicy of(int maxAttempts, long initialBackoffMillis) {
        return new RetryPolicy(maxAttempts, initialBackoffMillis, 2.0);
    }

    public long backoffFor(int attemptNumber) {
        if (attemptNumber <= 1) {
            return 0;
        }
        return (long) (initialBackoffMillis * Math.pow(backoffMultiplier, attemptNumber - 2));
    }
}
