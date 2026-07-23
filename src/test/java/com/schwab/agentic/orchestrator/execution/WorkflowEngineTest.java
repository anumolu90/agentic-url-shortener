package com.schwab.agentic.orchestrator.execution;

import com.schwab.agentic.orchestrator.governance.ApprovalStatus;
import com.schwab.agentic.orchestrator.graph.Criticality;
import com.schwab.agentic.orchestrator.graph.Gate;
import com.schwab.agentic.orchestrator.graph.GateOutcome;
import com.schwab.agentic.orchestrator.graph.RetryPolicy;
import com.schwab.agentic.orchestrator.graph.RunStatus;
import com.schwab.agentic.orchestrator.graph.StageNode;
import com.schwab.agentic.orchestrator.graph.StageStatus;
import com.schwab.agentic.orchestrator.graph.WorkflowGraph;
import com.schwab.agentic.orchestrator.observability.AuditLogger;
import com.schwab.agentic.orchestrator.observability.MetricsCollector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests the orchestration engine itself in isolation, with small synthetic
 * graphs, independent of any real scenario. This is the "critical
 * differentiator" of the assignment, so it gets the deepest test coverage:
 * sequencing, parallelism+sync, human approval, bounded retry, fallback,
 * rollback, safe-stop, degraded-vs-blocking criticality, and re-planning.
 */
class WorkflowEngineTest {

    private WorkflowEngine newEngine(Path tempDir) {
        AuditLogger auditLogger = new AuditLogger(tempDir.resolve("audit.jsonl").toString());
        return new WorkflowEngine(auditLogger, new MetricsCollector());
    }

    @Test
    void executesLinearChainInDependencyOrder(@TempDir Path tempDir) {
        List<String> executionOrder = new java.util.concurrent.CopyOnWriteArrayList<>();

        StageNode a = StageNode.builder("a", "A").executor(ctx -> {
            executionOrder.add("a");
            return StageResult.ok("done", Map.of());
        }).build();
        StageNode b = StageNode.builder("b", "B").dependsOn("a").executor(ctx -> {
            executionOrder.add("b");
            return StageResult.ok("done", Map.of());
        }).build();
        StageNode c = StageNode.builder("c", "C").dependsOn("b").executor(ctx -> {
            executionOrder.add("c");
            return StageResult.ok("done", Map.of());
        }).build();

        WorkflowGraph graph = WorkflowGraph.of(a, b, c);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-1", "scenario", graph, new ExecutionContext("run-1", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(executionOrder).containsExactly("a", "b", "c");
        assertThat(run.statusOf("a")).isEqualTo(StageStatus.SUCCEEDED);
        assertThat(run.statusOf("c")).isEqualTo(StageStatus.SUCCEEDED);
    }

    @Test
    void independentBranchesRunInParallelAndSyncAtJoin(@TempDir Path tempDir) throws InterruptedException {
        AtomicInteger concurrentCount = new AtomicInteger(0);
        AtomicInteger maxConcurrent = new AtomicInteger(0);

        StageNode root = StageNode.builder("root", "Root").executor(ctx -> StageResult.ok("done", Map.of())).build();
        StageNode left = StageNode.builder("left", "Left").dependsOn("root").executor(ctx -> {
            int c = concurrentCount.incrementAndGet();
            maxConcurrent.updateAndGet(m -> Math.max(m, c));
            Thread.sleep(150);
            concurrentCount.decrementAndGet();
            return StageResult.ok("done", Map.of());
        }).build();
        StageNode right = StageNode.builder("right", "Right").dependsOn("root").executor(ctx -> {
            int c = concurrentCount.incrementAndGet();
            maxConcurrent.updateAndGet(m -> Math.max(m, c));
            Thread.sleep(150);
            concurrentCount.decrementAndGet();
            return StageResult.ok("done", Map.of());
        }).build();
        StageNode join = StageNode.builder("join", "Join").dependsOn("left", "right")
                .executor(ctx -> StageResult.ok("done", Map.of())).build();

        WorkflowGraph graph = WorkflowGraph.of(root, left, right, join);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-2", "scenario", graph, new ExecutionContext("run-2", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(maxConcurrent.get()).isEqualTo(2); // proves real concurrent execution, not sequential
        assertThat(run.statusOf("join")).isEqualTo(StageStatus.SUCCEEDED);
    }

    @Test
    void humanApprovalPausesAndResumesExecution(@TempDir Path tempDir) {
        AtomicBoolean executed = new AtomicBoolean(false);
        StageNode gated = StageNode.builder("gated", "Gated")
                .requiresHumanApproval("needs sign-off")
                .executor(ctx -> {
                    executed.set(true);
                    return StageResult.ok("done", Map.of());
                }).build();

        WorkflowGraph graph = WorkflowGraph.of(gated);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-3", "scenario", graph, new ExecutionContext("run-3", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.AWAITING_APPROVAL);
        assertThat(executed.get()).isFalse();

        engine.submitApproval(run, "gated", ApprovalStatus.APPROVED, "reviewer", "ok");

        assertThat(executed.get()).isTrue();
        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
    }

    @Test
    void approvalRejectionOnBlockingStageHaltsRun(@TempDir Path tempDir) {
        AtomicBoolean rolledBack = new AtomicBoolean(false);
        StageNode upstream = StageNode.builder("upstream", "Upstream")
                .executor(ctx -> StageResult.ok("done", Map.of()))
                .rollbackHandler(ctx -> rolledBack.set(true))
                .build();
        StageNode gated = StageNode.builder("gated", "Gated")
                .dependsOn("upstream")
                .requiresHumanApproval("needs sign-off")
                .criticality(Criticality.BLOCKING)
                .executor(ctx -> StageResult.ok("done", Map.of()))
                .build();

        WorkflowGraph graph = WorkflowGraph.of(upstream, gated);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-4", "scenario", graph, new ExecutionContext("run-4", "scenario"));

        engine.submitApproval(run, "gated", ApprovalStatus.REJECTED, "reviewer", "not ready");

        assertThat(run.status()).isEqualTo(RunStatus.HALTED);
        assertThat(run.statusOf("gated")).isEqualTo(StageStatus.FAILED);
        assertThat(run.statusOf("upstream")).isEqualTo(StageStatus.ROLLED_BACK);
        assertThat(rolledBack.get()).isTrue();
    }

    @Test
    void retriesUpToMaxAttemptsThenSucceeds(@TempDir Path tempDir) {
        AtomicInteger calls = new AtomicInteger(0);
        StageNode flaky = StageNode.builder("flaky", "Flaky")
                .retryPolicy(RetryPolicy.of(3, 10))
                .executor(ctx -> {
                    int n = calls.incrementAndGet();
                    if (n < 3) {
                        return StageResult.failed("transient failure #" + n, List.of());
                    }
                    return StageResult.ok("succeeded on attempt " + n, Map.of());
                }).build();

        WorkflowGraph graph = WorkflowGraph.of(flaky);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-5", "scenario", graph, new ExecutionContext("run-5", "scenario"));

        assertThat(calls.get()).isEqualTo(3);
        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(run.statusOf("flaky")).isEqualTo(StageStatus.SUCCEEDED);
    }

    @Test
    void exhaustedRetriesFallBackToFallbackExecutor(@TempDir Path tempDir) {
        StageNode alwaysFails = StageNode.builder("primary", "Primary")
                .retryPolicy(RetryPolicy.of(2, 5))
                .executor(ctx -> StageResult.failed("always fails", List.of()))
                .fallback(ctx -> StageResult.ok("fallback succeeded", Map.of()))
                .build();

        WorkflowGraph graph = WorkflowGraph.of(alwaysFails);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-6", "scenario", graph, new ExecutionContext("run-6", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(run.statusOf("primary")).isEqualTo(StageStatus.SUCCEEDED);
    }

    @Test
    void blockingFailureWithNoFallbackRollsBackAndHalts(@TempDir Path tempDir) {
        AtomicBoolean rolledBack = new AtomicBoolean(false);
        StageNode upstream = StageNode.builder("upstream", "Upstream")
                .executor(ctx -> StageResult.ok("done", Map.of()))
                .rollbackHandler(ctx -> rolledBack.set(true))
                .build();
        StageNode failing = StageNode.builder("failing", "Failing")
                .dependsOn("upstream")
                .retryPolicy(RetryPolicy.of(2, 5))
                .criticality(Criticality.BLOCKING)
                .executor(ctx -> StageResult.failed("unrecoverable", List.of()))
                .build();
        StageNode neverReached = StageNode.builder("never", "Never")
                .dependsOn("failing")
                .executor(ctx -> StageResult.ok("done", Map.of()))
                .build();

        WorkflowGraph graph = WorkflowGraph.of(upstream, failing, neverReached);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-7", "scenario", graph, new ExecutionContext("run-7", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.HALTED);
        assertThat(run.statusOf("upstream")).isEqualTo(StageStatus.ROLLED_BACK);
        assertThat(run.statusOf("failing")).isEqualTo(StageStatus.FAILED);
        assertThat(rolledBack.get()).isTrue();
        assertThat(run.haltReason()).contains("failing");
    }

    @Test
    void degradedFailureSkipsOnlyDependentsButLetsSiblingsFinish(@TempDir Path tempDir) {
        StageNode root = StageNode.builder("root", "Root").executor(ctx -> StageResult.ok("done", Map.of())).build();
        StageNode degradedBranch = StageNode.builder("degraded", "Degraded")
                .dependsOn("root")
                .criticality(Criticality.DEGRADED)
                .executor(ctx -> StageResult.failed("optional feature failed", List.of()))
                .build();
        StageNode dependentOnDegraded = StageNode.builder("dependent", "Dependent")
                .dependsOn("degraded")
                .executor(ctx -> StageResult.ok("done", Map.of()))
                .build();
        StageNode independentSibling = StageNode.builder("sibling", "Sibling")
                .dependsOn("root")
                .executor(ctx -> StageResult.ok("done", Map.of()))
                .build();

        WorkflowGraph graph = WorkflowGraph.of(root, degradedBranch, dependentOnDegraded, independentSibling);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-8", "scenario", graph, new ExecutionContext("run-8", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.FAILED); // partial completion, not halted
        assertThat(run.statusOf("degraded")).isEqualTo(StageStatus.FAILED);
        assertThat(run.statusOf("dependent")).isEqualTo(StageStatus.SKIPPED);
        assertThat(run.statusOf("sibling")).isEqualTo(StageStatus.SUCCEEDED); // unaffected branch still ran
    }

    @Test
    void policyExitGateFailureIsTreatedAsStageFailure(@TempDir Path tempDir) {
        Gate rejectEverything = new Gate() {
            public String name() {
                return "always-reject";
            }

            public GateOutcome evaluate(ExecutionContext ctx) {
                return GateOutcome.fail("simulated policy violation");
            }
        };

        StageNode node = StageNode.builder("gated-exit", "GatedExit")
                .exitGate(rejectEverything)
                .criticality(Criticality.BLOCKING)
                .executor(ctx -> StageResult.ok("looks fine to me", Map.of()))
                .build();

        WorkflowGraph graph = WorkflowGraph.of(node);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-9", "scenario", graph, new ExecutionContext("run-9", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.HALTED);
        assertThat(run.failureReason("gated-exit")).contains("simulated policy violation");
    }

    @Test
    void replanInvalidatesAndReExecutesDependents(@TempDir Path tempDir) {
        AtomicInteger designRuns = new AtomicInteger(0);
        AtomicInteger implRuns = new AtomicInteger(0);

        StageNode design = StageNode.builder("design", "Design").executor(ctx -> {
            designRuns.incrementAndGet();
            return StageResult.ok("design v" + designRuns.get(), Map.of());
        }).build();

        StageNode implementation = StageNode.builder("implementation", "Implementation")
                .dependsOn("design")
                .executor(ctx -> {
                    int n = implRuns.incrementAndGet();
                    if (n == 1) {
                        return StageResult.okWithReplan("discovered new scope", Map.of(), Set.of("design"));
                    }
                    return StageResult.ok("implementation v" + n, Map.of());
                }).build();

        WorkflowGraph graph = WorkflowGraph.of(design, implementation);
        WorkflowEngine engine = newEngine(tempDir);
        WorkflowRun run = engine.start("run-10", "scenario", graph, new ExecutionContext("run-10", "scenario"));

        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(designRuns.get()).isEqualTo(2); // re-planned and re-executed
        assertThat(implRuns.get()).isEqualTo(2);   // re-executed after design was redone
    }

    @Test
    void decisionLineageRecordsEachSuccessfulStage(@TempDir Path tempDir) {
        StageNode a = StageNode.builder("a", "A").executor(ctx -> StageResult.ok("did a", Map.of())).build();
        StageNode b = StageNode.builder("b", "B").dependsOn("a").executor(ctx -> StageResult.ok("did b", Map.of())).build();

        WorkflowGraph graph = WorkflowGraph.of(a, b);
        WorkflowEngine engine = newEngine(tempDir);
        ExecutionContext ctx = new ExecutionContext("run-11", "scenario");
        engine.start("run-11", "scenario", graph, ctx);

        List<Decision> lineage = ctx.lineage();
        assertThat(lineage).extracting(Decision::stage).contains("a", "b");
    }
}
