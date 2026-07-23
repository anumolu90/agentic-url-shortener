package com.schwab.agentic.orchestrator.observability;

import com.schwab.agentic.orchestrator.graph.RunStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MetricsCollectorTest {

    @Test
    void aggregatesSuccessRateRetriesRollbacksAndMttrAcrossRuns() throws InterruptedException {
        MetricsCollector collector = new MetricsCollector();

        // Run 1: clean success, no retries.
        collector.forRun("run-1", "s");
        collector.recordAttempt("run-1", "stageA");
        collector.recordSuccess("run-1", "stageA", 10);
        collector.endRun("run-1", RunStatus.COMPLETED);

        // Run 2: one retry then recovers (MTTR sample), then halted overall.
        collector.forRun("run-2", "s");
        collector.recordAttempt("run-2", "stageA");
        collector.recordFailure("run-2", "stageA");
        Thread.sleep(20);
        collector.recordAttempt("run-2", "stageA");
        collector.recordSuccess("run-2", "stageA", 20);
        collector.recordRollback("run-2", "stageB");
        collector.endRun("run-2", RunStatus.HALTED);

        AggregateMetricsSnapshot snapshot = collector.aggregate();

        assertThat(snapshot.totalRuns()).isEqualTo(2);
        assertThat(snapshot.completedRuns()).isEqualTo(1);
        assertThat(snapshot.haltedRuns()).isEqualTo(1);
        assertThat(snapshot.successRate()).isEqualTo(0.5);
        assertThat(snapshot.avgRetriesPerRun()).isEqualTo(0.5); // 1 retry across 2 runs
        assertThat(snapshot.avgRollbacksPerRun()).isEqualTo(0.5); // 1 rollback across 2 runs
        assertThat(snapshot.avgMttrMillis()).isGreaterThan(0);
        assertThat(snapshot.avgEndToEndLatencyMillis()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void emptyCollectorReturnsZeroedSnapshot() {
        MetricsCollector collector = new MetricsCollector();
        AggregateMetricsSnapshot snapshot = collector.aggregate();

        assertThat(snapshot.totalRuns()).isZero();
        assertThat(snapshot.successRate()).isEqualTo(0.0);
    }
}
