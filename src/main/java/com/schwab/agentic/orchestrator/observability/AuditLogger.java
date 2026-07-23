package com.schwab.agentic.orchestrator.observability;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Append-only, audit-grade trail of every governance-relevant thing that
 * happens during a run: gate checks, retries, approvals, policy violations,
 * rollbacks, safe-stops. Kept both in memory (for the REST API) and mirrored
 * to a JSON-lines file on disk (for durability/traceability outside the
 * process lifetime -- the actual audit requirement this is standing in for).
 */
@Component
public class AuditLogger {

    private static final Logger log = LoggerFactory.getLogger(AuditLogger.class);

    private final Map<String, List<AuditEvent>> byRun = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final Path logPath;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    public AuditLogger(@Value("${orchestrator.audit-log-path:./data/audit-log.jsonl}") String path) {
        this.logPath = Path.of(path);
        try {
            if (logPath.getParent() != null) {
                Files.createDirectories(logPath.getParent());
            }
        } catch (IOException e) {
            log.warn("Could not create audit log directory: {}", e.getMessage());
        }
    }

    public synchronized void log(String runId, String stageId, AuditEventType type, String detail) {
        AuditEvent event = new AuditEvent(java.time.Instant.now(), runId, stageId, type, detail, sequence.incrementAndGet());
        byRun.computeIfAbsent(runId, k -> new CopyOnWriteArrayList<>()).add(event);
        appendToFile(event);
    }

    private void appendToFile(AuditEvent event) {
        try {
            String line = objectMapper.writeValueAsString(event) + System.lineSeparator();
            Files.writeString(logPath, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.warn("Failed to persist audit event (in-memory trail still intact): {}", e.getMessage());
        }
    }

    public List<AuditEvent> eventsFor(String runId) {
        return List.copyOf(byRun.getOrDefault(runId, List.of()));
    }

    public List<AuditEvent> allEvents() {
        return byRun.values().stream().flatMap(List::stream).sorted(
                java.util.Comparator.comparingLong(AuditEvent::correlationSeq)
        ).toList();
    }
}
