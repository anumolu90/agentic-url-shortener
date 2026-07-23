package com.schwab.agentic.shortener.config;

import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * In-memory read-through cache for hot short-link lookups so the common
 * redirect path avoids a DB round trip. Evicted explicitly on deactivate.
 * A distributed cache (e.g. Redis) would replace this at real scale without
 * changing ShortUrlService's call sites.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    @Bean
    public CacheManager cacheManager() {
        return new ConcurrentMapCacheManager("shortUrlLookup");
    }
}
