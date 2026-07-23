package com.schwab.agentic.shortener.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ShortUrlTest {

    @Test
    void neverExpiresWhenExpiresAtIsNull() {
        ShortUrl url = new ShortUrl("abc", "https://x.com", "hash", false, Instant.now(), null);
        assertThat(url.isExpired(Instant.now().plus(1000, ChronoUnit.DAYS))).isFalse();
    }

    @Test
    void notExpiredBeforeExpiresAt() {
        Instant now = Instant.now();
        ShortUrl url = new ShortUrl("abc", "https://x.com", "hash", false, now, now.plus(1, ChronoUnit.HOURS));
        assertThat(url.isExpired(now)).isFalse();
    }

    @Test
    void expiredAfterExpiresAt() {
        Instant now = Instant.now();
        ShortUrl url = new ShortUrl("abc", "https://x.com", "hash", false,
                now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));
        assertThat(url.isExpired(now)).isTrue();
    }

    @Test
    void clickCountIncrements() {
        ShortUrl url = new ShortUrl("abc", "https://x.com", "hash", false, Instant.now(), null);
        assertThat(url.getClickCount()).isZero();
        url.incrementClickCount();
        url.incrementClickCount();
        assertThat(url.getClickCount()).isEqualTo(2);
    }
}
