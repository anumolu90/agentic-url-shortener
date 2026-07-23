package com.schwab.agentic.shortener.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "click_event", indexes = {
        @Index(name = "idx_click_event_code", columnList = "code"),
        @Index(name = "idx_click_event_ts", columnList = "occurredAt")
})
public class ClickEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 16)
    private String code;

    @Column(nullable = false)
    private Instant occurredAt;

    @Column(length = 512)
    private String referrer;

    @Column(length = 256)
    private String userAgent;

    /** Hashed for privacy; never store raw IP. */
    @Column(length = 64)
    private String ipHash;

    protected ClickEvent() {
        // JPA
    }

    public ClickEvent(String code, Instant occurredAt, String referrer, String userAgent, String ipHash) {
        this.code = code;
        this.occurredAt = occurredAt;
        this.referrer = referrer;
        this.userAgent = userAgent;
        this.ipHash = ipHash;
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public String getReferrer() {
        return referrer;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public String getIpHash() {
        return ipHash;
    }
}
