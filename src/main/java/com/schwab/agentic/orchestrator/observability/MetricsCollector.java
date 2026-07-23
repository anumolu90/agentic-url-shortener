package com.schwab.agentic.orchestrator.observability;

import com.schwab.agentic.orchestrator.graph.RunStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks the reliability metrics the assignment calls out explicitly:
 * success rate, retry/rollback frequency, MTTR, and end-to-end latency --
 * per run and aggregated across every run this process has executed.
 */
@Component
public class MetricsCollector {

    private final Map<String, RunMetrics> runs = new ConcurrentHashMap<>();

    public RunMetrics forRun(String runId, String scenarioId) {
        return runs.computeIfAbsent(runId, k -> new RunMetrics(runId, scenarioId));
    }

    public void recordAttempt(String runId, String stageId) {
        forRun(runId, "").stage(stageId).attempts.incrementAndGet();
    }

    public void recordFailure(String runId, String stageId) {
        StageMetric m = forRun(runId, "").stage(stageId);
        m.retries.incrementAndGet();
        if (m.firstFailureAt == null) {
            m.firstFailureAt = Instant.now();
        }
    }

    public void recordSuccess(String runId, String stageId, long durationMillis) {
        StageMetric m = forRun(runId, "").stage(stageId);
        m.succeeded = true;
        m.durationMillis = durationMillis;
        if (m.firstFailureAt != null && m.recoveredAt == null) {
            m.recoveredAt = Instant.now();
        }
    }

    public void recordRollback(String runId, String stageId) {
        forRun(runId, "").stage(stageId).rolledBack = true;
    }

    public void endRun(String runId, RunStatus status) {
        RunMetrics m = runs.get(runId);
        if (m != null) {
            m.endedAt = Instant.now();
            m.finalStatus = status;
        }
    }

    public RunMetrics snapshot(String runId) {
        return runs.get(runId);
    }

    public AggregateMetricsSnapshot aggregate() {
        int total = runs.size();
        int completed = 0, halted = 0, failed = 0;
        long totalRetries = 0, totalRollbacks = 0;
        long totalMttrMillis = 0, mttrSamples = 0;
        long totalLatency = 0, finishedRuns = 0;

        for (RunMetrics m : runs.values()) {
            if (m.finalStatus == RunStatus.COMPLETED) completed++;
            else if (m.finalStatus == RunStatus.HALTED) halted++;
            else if (m.finalStatus == RunStatus.FAILED) failed++;

            for (StageMetric sm : m.perStage.values()) {
                totalRetries += sm.retries.get();
                if (sm.rolledBack) totalRollbacks++;
                if (sm.firstFailureAt != null && sm.recoveredAt != null) {
                    totalMttrMillis += sm.recoveredAt.toEpochMilli() - sm.firstFailureAt.toEpochMilli();
                    mttrSamples++;
                }
            }
            if (m.endedAt != null) {
                totalLatency += m.e2eLatencyMillis();
                finishedRuns++;
            }
        }

        double successRate = total == 0 ? 0.0 : (double) completed / total;
        double avgRetries = total == 0 ? 0.0 : (double) totalRetries / total;
        double avgRollbacks = total == 0 ? 0.0 : (double) totalRollbacks / total;
        double avgMttr = mttrSamples == 0 ? 0.0 : (double) totalMttrMillis / mttrSamples;
        double avgLatency = finishedRuns == 0 ? 0.0 : (double) totalLatency / finishedRuns;

        return new AggregateMetricsSnapshot(total, completed, halted, failed, successRate, avgRetries, avgRollbacks, avgMttr, avgLatency);
    }
}
