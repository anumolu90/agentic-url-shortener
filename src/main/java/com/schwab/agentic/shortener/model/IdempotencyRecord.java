package com.schwab.agentic.shortener.model;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Caches the response of a create-short-url request keyed by client-supplied
 * Idempotency-Key so retried POSTs (e.g. after a client-side timeout) don't
 * mint duplicate short codes.
 */
@Entity
@Table(name = "idempotency_record")
public class IdempotencyRecord {

    @Id
    @Column(length = 128)
    private String idempotencyKey;

    @Column(nullable = false, length = 16)
    private String resultCode;

    @Column(nullable = false)
    private Instant createdAt;

    protected IdempotencyRecord() {
        // JPA
    }

    public IdempotencyRecord(String idempotencyKey, String resultCode, Instant createdAt) {
        this.idempotencyKey = idempotencyKey;
        this.resultCode = resultCode;
        this.createdAt = createdAt;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getResultCode() {
        return resultCode;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
