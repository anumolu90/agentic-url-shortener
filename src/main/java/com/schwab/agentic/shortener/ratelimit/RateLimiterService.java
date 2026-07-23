package com.schwab.agentic.shortener.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Per-client-IP token bucket rate limiting. Protects the create and redirect
 * endpoints from abuse (e.g. scraping or link-bombing) without requiring an
 * external dependency like Redis for this prototype.
 */
@Service
public class RateLimiterService {

    private final ConcurrentMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    private final long capacity;
    private final long refillTokens;
    private final long refillPeriodMillis;

    public RateLimiterService(
            @Value("${shortener.ratelimit.capacity:20}") long capacity,
            @Value("${shortener.ratelimit.refill-tokens:20}") long refillTokens,
            @Value("${shortener.ratelimit.refill-period-millis:1000}") long refillPeriodMillis) {
        this.capacity = capacity;
        this.refillTokens = refillTokens;
        this.refillPeriodMillis = refillPeriodMillis;
    }

    public boolean tryConsume(String clientKey) {
        TokenBucket bucket = buckets.computeIfAbsent(clientKey,
                k -> new TokenBucket(capacity, refillTokens, refillPeriodMillis));
        return bucket.tryConsume();
    }
}
