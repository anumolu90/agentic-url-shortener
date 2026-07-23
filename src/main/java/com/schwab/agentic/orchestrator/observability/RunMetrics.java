package com.schwab.agentic.orchestrator.observability;

import com.schwab.agentic.orchestrator.graph.RunStatus;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class RunMetrics {
    public final String runId;
    public final String scenarioId;
    public final Instant startedAt = Instant.now();
    public volatile Instant endedAt;
    public volatile RunStatus finalStatus;
    public final Map<String, StageMetric> perStage = new ConcurrentHashMap<>();

    public RunMetrics(String runId, String scenarioId) {
        this.runId = runId;
        this.scenarioId = scenarioId;
    }

    public StageMetric stage(String stageId) {
        return perStage.computeIfAbsent(stageId, k -> new StageMetric());
    }

    public long e2eLatencyMillis() {
        Instant end = endedAt != null ? endedAt : Instant.now();
        return end.toEpochMilli() - startedAt.toEpochMilli();
    }
}
