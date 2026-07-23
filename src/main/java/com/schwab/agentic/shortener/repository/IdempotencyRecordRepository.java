package com.schwab.agentic.shortener.repository;

import com.schwab.agentic.shortener.model.IdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, String> {
}
