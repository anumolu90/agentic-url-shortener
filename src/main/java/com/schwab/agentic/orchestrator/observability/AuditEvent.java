package com.schwab.agentic.orchestrator.observability;

import java.time.Instant;

public record AuditEvent(
        Instant timestamp,
        String runId,
        String stageId,
        AuditEventType type,
        String detail,
        long correlationSeq
) {
}
