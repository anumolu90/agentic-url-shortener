package com.schwab.agentic.shortener.ratelimit;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Simple thread-safe token-bucket. Refills lazily on each {@link #tryConsume()}
 * call based on elapsed time, so no background thread is needed.
 */
public class TokenBucket {

    private final long capacity;
    private final double refillTokensPerMillis;
    private final AtomicLong availableTokens;
    private volatile long lastRefillTimestamp;

    public TokenBucket(long capacity, long refillTokens, long refillPeriodMillis) {
        this.capacity = capacity;
        this.refillTokensPerMillis = (double) refillTokens / (double) refillPeriodMillis;
        this.availableTokens = new AtomicLong(capacity);
        this.lastRefillTimestamp = System.currentTimeMillis();
    }

    public synchronized boolean tryConsume() {
        refill();
        if (availableTokens.get() > 0) {
            availableTokens.decrementAndGet();
            return true;
        }
        return false;
    }

    private void refill() {
        long now = System.currentTimeMillis();
        long elapsed = now - lastRefillTimestamp;
        if (elapsed <= 0) {
            return;
        }
        long generated = (long) (elapsed * refillTokensPerMillis);
        if (generated > 0) {
            long newValue = Math.min(capacity, availableTokens.get() + generated);
            availableTokens.set(newValue);
            lastRefillTimestamp = now;
        }
    }
}
