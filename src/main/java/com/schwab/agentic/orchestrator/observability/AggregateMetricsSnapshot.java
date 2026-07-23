package com.schwab.agentic.orchestrator.observability;

public record AggregateMetricsSnapshot(
        int totalRuns,
        int completedRuns,
        int haltedRuns,
        int failedRuns,
        double successRate,
        double avgRetriesPerRun,
        double avgRollbacksPerRun,
        double avgMttrMillis,
        double avgEndToEndLatencyMillis
) {
}
