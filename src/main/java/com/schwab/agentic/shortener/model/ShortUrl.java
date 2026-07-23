package com.schwab.agentic.shortener.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "short_url", indexes = {
        @Index(name = "idx_short_url_long_url_hash", columnList = "longUrlHash")
})
public class ShortUrl {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 16)
    private String code;

    @Column(nullable = false, length = 2048)
    private String longUrl;

    /** SHA-256 hash of longUrl, used to dedupe non-custom-alias creations. */
    @Column(nullable = false, length = 64)
    private String longUrlHash;

    @Column(nullable = false)
    private boolean customAlias;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant expiresAt;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private long clickCount = 0L;

    protected ShortUrl() {
        // JPA
    }

    public ShortUrl(String code, String longUrl, String longUrlHash, boolean customAlias,
                     Instant createdAt, Instant expiresAt) {
        this.code = code;
        this.longUrl = longUrl;
        this.longUrlHash = longUrlHash;
        this.customAlias = customAlias;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.active = true;
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && now.isAfter(expiresAt);
    }

    public void incrementClickCount() {
        this.clickCount++;
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getLongUrl() {
        return longUrl;
    }

    public String getLongUrlHash() {
        return longUrlHash;
    }

    public boolean isCustomAlias() {
        return customAlias;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public long getClickCount() {
        return clickCount;
    }
}
