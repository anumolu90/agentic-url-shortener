package com.schwab.agentic.orchestrator.web.dto;

import com.schwab.agentic.orchestrator.observability.RunMetrics;
import com.schwab.agentic.orchestrator.observability.StageMetric;

import java.util.List;

public record RunMetricsResponse(
        String runId,
        String scenarioId,
        long e2eLatencyMillis,
        String finalStatus,
        List<StageMetricView> stages
) {
    public record StageMetricView(String stageId, int attempts, int retries, boolean succeeded,
                                   boolean rolledBack, Long mttrMillis, long durationMillis) {
    }

    public static RunMetricsResponse from(RunMetrics m) {
        List<StageMetricView> stages = m.perStage.entrySet().stream()
                .map(e -> {
                    StageMetric sm = e.getValue();
                    Long mttr = (sm.firstFailureAt != null && sm.recoveredAt != null)
                            ? sm.recoveredAt.toEpochMilli() - sm.firstFailureAt.toEpochMilli()
                            : null;
                    return new StageMetricView(e.getKey(), sm.attempts.get(), sm.retries.get(),
                            sm.succeeded, sm.rolledBack, mttr, sm.durationMillis);
                })
                .toList();

        return new RunMetricsResponse(m.runId, m.scenarioId, m.e2eLatencyMillis(),
                m.finalStatus != null ? m.finalStatus.name() : "IN_PROGRESS", stages);
    }
}
