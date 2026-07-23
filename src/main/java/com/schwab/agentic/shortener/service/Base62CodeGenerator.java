package com.schwab.agentic.shortener.service;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Generates short, URL-safe codes from the base62 alphabet [0-9a-zA-Z].
 * Codes are drawn from a cryptographically random source rather than a
 * sequential counter so that short codes are not guessable/enumerable
 * (a common URL-shortener abuse vector).
 */
@Component
public class Base62CodeGenerator {

    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int DEFAULT_LENGTH = 7;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        return generate(DEFAULT_LENGTH);
    }

    public String generate(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
