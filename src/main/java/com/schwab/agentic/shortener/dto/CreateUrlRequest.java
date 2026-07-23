package com.schwab.agentic.shortener.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record CreateUrlRequest(

        @NotBlank
        String longUrl,

        @Pattern(regexp = "^[A-Za-z0-9_-]{3,16}$", message = "customAlias must be 3-16 chars of letters, digits, - or _")
        String customAlias,

        @Positive
        Long ttlSeconds
) {
}
