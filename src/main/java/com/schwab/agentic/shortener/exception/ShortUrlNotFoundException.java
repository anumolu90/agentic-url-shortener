package com.schwab.agentic.shortener.exception;

public class ShortUrlNotFoundException extends RuntimeException {
    public ShortUrlNotFoundException(String code) {
        super("No short URL found for code: " + code);
    }
}
