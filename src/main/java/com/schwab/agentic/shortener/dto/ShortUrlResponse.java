package com.schwab.agentic.shortener.dto;

import com.schwab.agentic.shortener.model.ShortUrl;

import java.time.Instant;

public record ShortUrlResponse(
        String code,
        String shortUrl,
        String longUrl,
        Instant createdAt,
        Instant expiresAt,
        boolean customAlias,
        long clickCount
) {
    public static ShortUrlResponse from(ShortUrl entity, String baseUrl) {
        return new ShortUrlResponse(
                entity.getCode(),
                baseUrl + "/" + entity.getCode(),
                entity.getLongUrl(),
                entity.getCreatedAt(),
                entity.getExpiresAt(),
                entity.isCustomAlias(),
                entity.getClickCount()
        );
    }
}
