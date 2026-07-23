package com.schwab.agentic.shortener.repository;

import com.schwab.agentic.shortener.model.ShortUrl;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ShortUrlRepository extends JpaRepository<ShortUrl, Long> {

    Optional<ShortUrl> findByCode(String code);

    Optional<ShortUrl> findFirstByLongUrlHashAndCustomAliasFalseAndActiveTrue(String longUrlHash);

    boolean existsByCode(String code);
}
