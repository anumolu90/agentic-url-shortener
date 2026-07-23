package com.schwab.agentic.shortener.service;

import com.schwab.agentic.shortener.dto.AnalyticsResponse;
import com.schwab.agentic.shortener.dto.CreateUrlRequest;
import com.schwab.agentic.shortener.exception.*;
import com.schwab.agentic.shortener.model.ClickEvent;
import com.schwab.agentic.shortener.model.IdempotencyRecord;
import com.schwab.agentic.shortener.model.ShortUrl;
import com.schwab.agentic.shortener.repository.ClickEventRepository;
import com.schwab.agentic.shortener.repository.IdempotencyRecordRepository;
import com.schwab.agentic.shortener.repository.ShortUrlRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ShortUrlService {

    private static final Logger log = LoggerFactory.getLogger(ShortUrlService.class);
    private static final int MAX_CODE_GENERATION_ATTEMPTS = 5;
    private static final Pattern URL_PATTERN = Pattern.compile("^https?://[^\\s]+\\.[^\\s]{2,}$");
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private final ShortUrlRepository shortUrlRepository;
    private final ClickEventRepository clickEventRepository;
    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final Base62CodeGenerator codeGenerator;

    public ShortUrlService(ShortUrlRepository shortUrlRepository,
                            ClickEventRepository clickEventRepository,
                            IdempotencyRecordRepository idempotencyRecordRepository,
                            Base62CodeGenerator codeGenerator) {
        this.shortUrlRepository = shortUrlRepository;
        this.clickEventRepository = clickEventRepository;
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.codeGenerator = codeGenerator;
    }

    @Transactional
    public ShortUrl createShortUrl(CreateUrlRequest request, String idempotencyKey) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<IdempotencyRecord> existing = idempotencyRecordRepository.findById(idempotencyKey);
            if (existing.isPresent()) {
                log.info("Idempotent replay for key={} -> code={}", idempotencyKey, existing.get().getResultCode());
                return shortUrlRepository.findByCode(existing.get().getResultCode())
                        .orElseThrow(() -> new ShortUrlNotFoundException(existing.get().getResultCode()));
            }
        }

        validateLongUrl(request.longUrl());
        String longUrlHash = sha256(request.longUrl());
        Instant now = Instant.now();
        Instant expiresAt = request.ttlSeconds() != null ? now.plus(Duration.ofSeconds(request.ttlSeconds())) : null;

        ShortUrl entity;
        if (request.customAlias() != null && !request.customAlias().isBlank()) {
            if (shortUrlRepository.existsByCode(request.customAlias())) {
                throw new AliasTakenException(request.customAlias());
            }
            entity = new ShortUrl(request.customAlias(), request.longUrl(), longUrlHash, true, now, expiresAt);
        } else {
            Optional<ShortUrl> dedup = shortUrlRepository
                    .findFirstByLongUrlHashAndCustomAliasFalseAndActiveTrue(longUrlHash);
            if (dedup.isPresent() && !dedup.get().isExpired(now)) {
                log.info("Deduped create request against existing code={}", dedup.get().getCode());
                entity = dedup.get();
                if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                    idempotencyRecordRepository.save(new IdempotencyRecord(idempotencyKey, entity.getCode(), now));
                }
                return entity;
            }
            entity = new ShortUrl(generateUniqueCode(), request.longUrl(), longUrlHash, false, now, expiresAt);
        }

        ShortUrl saved = shortUrlRepository.save(entity);
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            idempotencyRecordRepository.save(new IdempotencyRecord(idempotencyKey, saved.getCode(), now));
        }
        return saved;
    }

    private String generateUniqueCode() {
        for (int attempt = 1; attempt <= MAX_CODE_GENERATION_ATTEMPTS; attempt++) {
            String candidate = codeGenerator.generate();
            if (!shortUrlRepository.existsByCode(candidate)) {
                return candidate;
            }
            log.warn("Code collision on attempt {}/{} for candidate={}", attempt, MAX_CODE_GENERATION_ATTEMPTS, candidate);
        }
        throw new CodeGenerationException("Exhausted " + MAX_CODE_GENERATION_ATTEMPTS + " attempts generating a unique code");
    }

    private void validateLongUrl(String longUrl) {
        if (longUrl == null || longUrl.length() > 2048 || !URL_PATTERN.matcher(longUrl).matches()) {
            throw new InvalidUrlException("longUrl must be a well-formed http(s) URL under 2048 characters");
        }
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    @Cacheable(value = "shortUrlLookup", key = "#code")
    @Transactional(readOnly = true)
    public ShortUrl resolve(String code) {
        ShortUrl shortUrl = shortUrlRepository.findByCode(code)
                .orElseThrow(() -> new ShortUrlNotFoundException(code));
        if (!shortUrl.isActive()) {
            throw new ShortUrlNotFoundException(code);
        }
        if (shortUrl.isExpired(Instant.now())) {
            throw new ShortUrlExpiredException(code);
        }
        return shortUrl;
    }

    /**
     * Analytics/click-count writes must never break the redirect path.
     * Failures here are logged and swallowed by design.
     */
    @Transactional
    public void recordClickBestEffort(String code, String referrer, String userAgent, String ipHash) {
        try {
            ClickEvent event = new ClickEvent(code, Instant.now(), referrer, userAgent, ipHash);
            clickEventRepository.save(event);
            shortUrlRepository.findByCode(code).ifPresent(url -> {
                url.incrementClickCount();
                shortUrlRepository.save(url);
            });
        } catch (Exception e) {
            log.warn("Failed to record click for code={} (non-fatal): {}", code, e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public AnalyticsResponse getAnalytics(String code) {
        ShortUrl shortUrl = shortUrlRepository.findByCode(code)
                .orElseThrow(() -> new ShortUrlNotFoundException(code));

        List<ClickEvent> events = clickEventRepository.findByCodeOrderByOccurredAtDesc(code);

        Map<String, Long> byDay = events.stream()
                .collect(Collectors.groupingBy(e -> DAY_FORMAT.format(e.getOccurredAt()), Collectors.counting()));

        List<AnalyticsResponse.ReferrerCount> topReferrers = events.stream()
                .map(e -> e.getReferrer() == null || e.getReferrer().isBlank() ? "(direct)" : e.getReferrer())
                .collect(Collectors.groupingBy(r -> r, Collectors.counting()))
                .entrySet().stream()
                .map(e -> new AnalyticsResponse.ReferrerCount(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(AnalyticsResponse.ReferrerCount::count).reversed())
                .limit(5)
                .toList();

        return new AnalyticsResponse(code, shortUrl.getClickCount(), byDay, topReferrers);
    }

    @Transactional
    @CacheEvict(value = "shortUrlLookup", key = "#code")
    public void deactivate(String code) {
        ShortUrl shortUrl = shortUrlRepository.findByCode(code)
                .orElseThrow(() -> new ShortUrlNotFoundException(code));
        shortUrl.setActive(false);
        shortUrlRepository.save(shortUrl);
    }

    @Transactional(readOnly = true)
    public ShortUrl getForQrCode(String code) {
        return shortUrlRepository.findByCode(code)
                .orElseThrow(() -> new ShortUrlNotFoundException(code));
    }
}
