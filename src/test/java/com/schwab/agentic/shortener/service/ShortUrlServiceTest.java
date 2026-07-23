package com.schwab.agentic.shortener.service;

import com.schwab.agentic.shortener.dto.CreateUrlRequest;
import com.schwab.agentic.shortener.exception.AliasTakenException;
import com.schwab.agentic.shortener.exception.CodeGenerationException;
import com.schwab.agentic.shortener.exception.InvalidUrlException;
import com.schwab.agentic.shortener.exception.ShortUrlExpiredException;
import com.schwab.agentic.shortener.exception.ShortUrlNotFoundException;
import com.schwab.agentic.shortener.model.IdempotencyRecord;
import com.schwab.agentic.shortener.model.ShortUrl;
import com.schwab.agentic.shortener.repository.ClickEventRepository;
import com.schwab.agentic.shortener.repository.IdempotencyRecordRepository;
import com.schwab.agentic.shortener.repository.ShortUrlRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShortUrlServiceTest {

    @Mock
    ShortUrlRepository shortUrlRepository;
    @Mock
    ClickEventRepository clickEventRepository;
    @Mock
    IdempotencyRecordRepository idempotencyRecordRepository;
    @Mock
    Base62CodeGenerator codeGenerator;

    ShortUrlService service;

    @BeforeEach
    void setUp() {
        service = new ShortUrlService(shortUrlRepository, clickEventRepository, idempotencyRecordRepository, codeGenerator);
    }

    @Test
    void createsShortUrlWithGeneratedCode() {
        when(codeGenerator.generate()).thenReturn("abc1234");
        when(shortUrlRepository.existsByCode("abc1234")).thenReturn(false);
        when(shortUrlRepository.findFirstByLongUrlHashAndCustomAliasFalseAndActiveTrue(anyString()))
                .thenReturn(Optional.empty());
        when(shortUrlRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ShortUrl result = service.createShortUrl(new CreateUrlRequest("https://example.com/page", null, null), null);

        assertThat(result.getCode()).isEqualTo("abc1234");
        assertThat(result.getLongUrl()).isEqualTo("https://example.com/page");
        verify(shortUrlRepository).save(any());
    }

    @Test
    void rejectsInvalidUrl() {
        assertThatThrownBy(() -> service.createShortUrl(new CreateUrlRequest("not-a-url", null, null), null))
                .isInstanceOf(InvalidUrlException.class);
        verifyNoInteractions(shortUrlRepository);
    }

    @Test
    void customAliasAlreadyTakenThrows() {
        when(shortUrlRepository.existsByCode("mybrand")).thenReturn(true);

        assertThatThrownBy(() -> service.createShortUrl(
                new CreateUrlRequest("https://example.com/x", "mybrand", null), null))
                .isInstanceOf(AliasTakenException.class);
    }

    @Test
    void dedupesIdenticalLongUrlWithoutCustomAlias() {
        ShortUrl existing = new ShortUrl("existing1", "https://example.com/dup", "hash", false, Instant.now(), null);
        when(shortUrlRepository.findFirstByLongUrlHashAndCustomAliasFalseAndActiveTrue(anyString()))
                .thenReturn(Optional.of(existing));

        ShortUrl result = service.createShortUrl(new CreateUrlRequest("https://example.com/dup", null, null), null);

        assertThat(result.getCode()).isEqualTo("existing1");
        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    void idempotencyKeyReplayReturnsSameResultWithoutCreating() {
        ShortUrl existing = new ShortUrl("replayed", "https://example.com/y", "hash", false, Instant.now(), null);
        when(idempotencyRecordRepository.findById("key-1"))
                .thenReturn(Optional.of(new IdempotencyRecord("key-1", "replayed", Instant.now())));
        when(shortUrlRepository.findByCode("replayed")).thenReturn(Optional.of(existing));

        ShortUrl result = service.createShortUrl(new CreateUrlRequest("https://example.com/y", null, null), "key-1");

        assertThat(result.getCode()).isEqualTo("replayed");
        verify(shortUrlRepository, never()).save(any());
    }

    @Test
    void exhaustsCodeGenerationAttemptsOnRepeatedCollision() {
        when(codeGenerator.generate()).thenReturn("dupe123");
        when(shortUrlRepository.existsByCode("dupe123")).thenReturn(true);
        when(shortUrlRepository.findFirstByLongUrlHashAndCustomAliasFalseAndActiveTrue(anyString()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createShortUrl(
                new CreateUrlRequest("https://example.com/z", null, null), null))
                .isInstanceOf(CodeGenerationException.class);
    }

    @Test
    void resolveThrowsNotFoundForUnknownCode() {
        when(shortUrlRepository.findByCode("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve("missing"))
                .isInstanceOf(ShortUrlNotFoundException.class);
    }

    @Test
    void resolveThrowsExpiredForExpiredCode() {
        ShortUrl expired = new ShortUrl("gone1234", "https://example.com/g", "hash", false,
                Instant.now().minusSeconds(3600), Instant.now().minusSeconds(60));
        when(shortUrlRepository.findByCode("gone1234")).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.resolve("gone1234"))
                .isInstanceOf(ShortUrlExpiredException.class);
    }

    @Test
    void recordClickFailureIsSwallowedAndDoesNotPropagate() {
        when(clickEventRepository.save(any())).thenThrow(new RuntimeException("db down"));

        service.recordClickBestEffort("abc1234", "https://ref.com", "UA", "iphash");
        // no exception thrown -- redirect path must never fail because analytics failed
    }
}
