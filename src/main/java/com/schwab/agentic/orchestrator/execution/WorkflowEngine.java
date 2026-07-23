package com.schwab.agentic.orchestrator.execution;

import com.schwab.agentic.orchestrator.governance.ApprovalRequest;
import com.schwab.agentic.orchestrator.governance.ApprovalStatus;
import com.schwab.agentic.orchestrator.graph.*;
import com.schwab.agentic.orchestrator.observability.AuditEventType;
import com.schwab.agentic.orchestrator.observability.AuditLogger;
import com.schwab.agentic.orchestrator.observability.MetricsCollector;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The orchestration core: walks the {@link WorkflowGraph} for one
 * {@link WorkflowRun}, scheduling nodes whose dependencies are satisfied
 * (in parallel where possible), enforcing entry/exit gates, bounded
 * retries, fallback, rollback, safe-stop, human-approval checkpoints, and
 * dynamic re-planning. All governance-relevant events are written to the
 * {@link AuditLogger}; all reliability numbers feed {@link MetricsCollector}.
 *
 * Execution model: {@link #advance(WorkflowRun)} runs synchronously on the
 * calling thread up to the next point the run cannot proceed without
 * external input (a pending human approval) or has reached a terminal
 * state. Nodes within one "ready" batch execute concurrently via a shared
 * thread pool and are joined before the next batch is computed, which is
 * what gives independent branches (e.g. Testing + Documentation) real
 * parallelism with a synchronization point at their common downstream
 * dependency (e.g. Release).
 */
@Component
public class WorkflowEngine {

    private static final Logger log = LoggerFactory.getLogger(WorkflowEngine.class);

    private final AuditLogger auditLogger;
    private final MetricsCollector metricsCollector;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);

    public WorkflowEngine(AuditLogger auditLogger, MetricsCollector metricsCollector) {
        this.auditLogger = auditLogger;
        this.metricsCollector = metricsCollector;
    }

    public WorkflowRun start(String runId, String scenarioId, WorkflowGraph graph, ExecutionContext context) {
        WorkflowRun run = new WorkflowRun(runId, scenarioId, graph, context);
        metricsCollector.forRun(runId, scenarioId);
        auditLogger.log(runId, null, AuditEventType.RUN_STARTED, "scenario=" + scenarioId);
        advance(run);
        return run;
    }

    public void submitApproval(WorkflowRun run, String stageId, ApprovalStatus decision, String approver, String comment) {
        ApprovalRequest request = run.approvalFor(stageId);
        if (request == null || request.status() != ApprovalStatus.PENDING) {
            throw new IllegalStateException("No pending approval for stage " + stageId);
        }
        request.resolve(decision, approver, comment);
        run.context().putAttribute("approval." + stageId + ".decision", decision.name());
        run.context().putAttribute("approval." + stageId + ".approver", approver);
        run.context().putAttribute("approval." + stageId + ".comment", comment);
        auditLogger.log(run.runId(), stageId,
                decision == ApprovalStatus.APPROVED ? AuditEventType.APPROVAL_GRANTED : AuditEventType.APPROVAL_REJECTED,
                approver + (comment != null ? ": " + comment : ""));
        advance(run);
    }

    private void advance(WorkflowRun run) {
        if (isTerminalRunStatus(run.status())) {
            return;
        }

        boolean progressed = true;
        while (progressed) {
            progressed = false;

            for (StageNode node : run.graph().allNodes()) {
                if (run.statusOf(node.id()) == StageStatus.AWAITING_APPROVAL) {
                    ApprovalRequest req = run.approvalFor(node.id());
                    if (req.status() == ApprovalStatus.APPROVED) {
                        run.setStatus(node.id(), StageStatus.PENDING);
                        progressed = true;
                    } else if (req.status() == ApprovalStatus.REJECTED) {
                        handlePermanentFailure(run, node, "Human approval rejected: "
                                + (req.comment() != null ? req.comment() : "no comment provided"));
                        progressed = true;
                    }
                }
            }

            List<StageNode> ready = readyNodes(run);
            List<StageNode> toExecute = new ArrayList<>();
            for (StageNode node : ready) {
                if (node.requiresHumanApproval() && run.approvalFor(node.id()) == null) {
                    ApprovalRequest req = new ApprovalRequest(run.runId(), node.id(), node.approvalReason());
                    run.putApproval(node.id(), req);
                    run.setStatus(node.id(), StageStatus.AWAITING_APPROVAL);
                    auditLogger.log(run.runId(), node.id(), AuditEventType.APPROVAL_REQUESTED, node.approvalReason());
                } else {
                    toExecute.add(node);
                }
            }

            if (!toExecute.isEmpty()) {
                List<CompletableFuture<Void>> futures = toExecute.stream()
                        .map(node -> {
                            run.setStatus(node.id(), StageStatus.RUNNING);
                            return CompletableFuture.runAsync(() -> executeNodeWithRetries(run, node), executor);
                        })
                        .toList();
                CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
                progressed = true;
            }

            if (run.status() == RunStatus.HALTED) {
                break;
            }
        }

        finalizeIfDone(run);
    }

    private List<StageNode> readyNodes(WorkflowRun run) {
        List<StageNode> ready = new ArrayList<>();
        for (StageNode node : run.graph().allNodes()) {
            StageStatus status = run.statusOf(node.id());
            if (status != StageStatus.PENDING && status != StageStatus.STALE) {
                continue;
            }
            boolean depsSatisfied = node.dependsOn().stream()
                    .allMatch(dep -> run.statusOf(dep) == StageStatus.SUCCEEDED);
            if (depsSatisfied) {
                ready.add(node);
            }
        }
        return ready;
    }

    private void executeNodeWithRetries(WorkflowRun run, StageNode node) {
        ExecutionContext ctx = run.context();
        String stageId = node.id();
        String runId = run.runId();
        long stageStart = System.currentTimeMillis();

        GateOutcome entryOutcome = node.entryGate().evaluate(ctx);
        auditLogger.log(runId, stageId, AuditEventType.STAGE_ENTRY_GATE_CHECK, entryOutcome.reason());
        if (!entryOutcome.passed()) {
            handlePermanentFailure(run, node, "Entry gate '" + node.entryGate().name() + "' failed: " + entryOutcome.reason());
            return;
        }

        int maxAttempts = node.retryPolicy().maxAttempts();
        boolean succeeded = false;
        StageResult successResult = null;
        String lastFailureReason = "unknown failure";

        for (int attempt = 1; attempt <= maxAttempts && !succeeded; attempt++) {
            metricsCollector.recordAttempt(runId, stageId);
            auditLogger.log(runId, stageId, AuditEventType.STAGE_STARTED, "attempt " + attempt + "/" + maxAttempts);

            try {
                StageResult result = node.executor().execute(ctx);
                ctx.putResult(stageId, result);
                GateOutcome exitOutcome = node.exitGate().evaluate(ctx);
                auditLogger.log(runId, stageId, AuditEventType.STAGE_EXIT_GATE_CHECK, exitOutcome.reason());

                if (result.success() && exitOutcome.passed()) {
                    succeeded = true;
                    successResult = result;
                } else if (!exitOutcome.passed()) {
                    lastFailureReason = "Exit gate '" + node.exitGate().name() + "' failed: " + exitOutcome.reason();
                    auditLogger.log(runId, stageId, AuditEventType.POLICY_VIOLATION, exitOutcome.reason());
                } else {
                    lastFailureReason = result.notes();
                }
            } catch (Exception e) {
                lastFailureReason = e.getClass().getSimpleName() + ": " + e.getMessage();
                log.debug("Stage {} attempt {} threw", stageId, attempt, e);
            }

            if (!succeeded) {
                metricsCollector.recordFailure(runId, stageId);
                run.setFailureReason(stageId, lastFailureReason);
                auditLogger.log(runId, stageId, AuditEventType.STAGE_ATTEMPT_FAILED, lastFailureReason);
                if (attempt < maxAttempts) {
                    long backoff = node.retryPolicy().backoffFor(attempt + 1);
                    run.setStatus(stageId, StageStatus.RETRYING);
                    auditLogger.log(runId, stageId, AuditEventType.STAGE_RETRY_SCHEDULED, "next attempt after " + backoff + "ms backoff");
                    sleep(backoff);
                }
            }
        }

        if (succeeded) {
            completeStageSuccess(run, node, successResult, stageStart, false);
            return;
        }

        if (node.fallback().isPresent()) {
            try {
                StageResult fbResult = node.fallback().get().execute(ctx);
                ctx.putResult(stageId, fbResult);
                GateOutcome exitOutcome = node.exitGate().evaluate(ctx);
                if (fbResult.success() && exitOutcome.passed()) {
                    completeStageSuccess(run, node, fbResult, stageStart, true);
                    return;
                }
                lastFailureReason = "Fallback result rejected by exit gate: " + exitOutcome.reason();
            } catch (Exception e) {
                lastFailureReason = "Fallback executor threw: " + e.getMessage();
            }
        }

        handlePermanentFailure(run, node, lastFailureReason);
    }

    private void completeStageSuccess(WorkflowRun run, StageNode node, StageResult result, long stageStart, boolean viaFallback) {
        long duration = System.currentTimeMillis() - stageStart;
        metricsCollector.recordSuccess(run.runId(), node.id(), duration);
        run.setStatus(node.id(), StageStatus.SUCCEEDED);
        auditLogger.log(run.runId(), node.id(),
                viaFallback ? AuditEventType.STAGE_FALLBACK_USED : AuditEventType.STAGE_SUCCEEDED, result.notes());
        run.context().recordDecision(Decision.of(node.id(), (viaFallback ? "fallback:" : "agent:") + node.id(),
                result.notes(),
                viaFallback ? "Primary attempts exhausted; fallback executor produced an accepted result"
                        : "Stage completed and cleared its exit gate",
                List.copyOf(node.dependsOn()), List.copyOf(result.artifacts().keySet())));
        handleReplanIfNeeded(run, node, result);
    }

    private void handleReplanIfNeeded(WorkflowRun run, StageNode sourceNode, StageResult result) {
        if (!result.triggersReplan()) {
            return;
        }
        Set<String> allTargets = new LinkedHashSet<>();
        for (String target : result.replanTargets()) {
            allTargets.add(target);
            allTargets.addAll(run.graph().transitiveDependents(target));
        }
        for (String targetId : allTargets) {
            run.setStatus(targetId, StageStatus.STALE);
            StageNode targetNode = run.graph().node(targetId);
            if (targetNode.requiresHumanApproval()) {
                run.clearApproval(targetId); // force a fresh approval on re-run
            }
        }
        auditLogger.log(run.runId(), sourceNode.id(), AuditEventType.REPLAN_TRIGGERED,
                "Upstream output changed; invalidated and re-queued: " + allTargets);
        run.context().recordDecision(Decision.of(sourceNode.id(), "engine",
                "Re-plan triggered by " + sourceNode.id(),
                "Stage output changed assumptions relied on by: " + allTargets,
                List.of(sourceNode.id()), List.copyOf(allTargets)));
    }

    private void handlePermanentFailure(WorkflowRun run, StageNode node, String reason) {
        auditLogger.log(run.runId(), node.id(), AuditEventType.STAGE_FAILED_PERMANENTLY, reason);
        run.setStatus(node.id(), StageStatus.FAILED);
        run.setFailureReason(node.id(), reason);
        run.context().recordDecision(Decision.of(node.id(), "engine", "Stage failed permanently", reason,
                List.copyOf(node.dependsOn()), List.of()));

        if (node.criticality() == Criticality.BLOCKING) {
            rollback(run);
            run.setStatus(RunStatus.HALTED);
            run.setHaltReason("Blocking stage '" + node.id() + "' failed permanently: " + reason);
            auditLogger.log(run.runId(), node.id(), AuditEventType.SAFE_STOP_TRIGGERED, run.haltReason());
        } else {
            Set<String> dependents = run.graph().transitiveDependents(node.id());
            for (String depId : dependents) {
                StageStatus current = run.statusOf(depId);
                if (current == StageStatus.SUCCEEDED || current == StageStatus.FAILED
                        || current == StageStatus.SKIPPED || current == StageStatus.ROLLED_BACK) {
                    continue;
                }
                run.setStatus(depId, StageStatus.SKIPPED);
                auditLogger.log(run.runId(), depId, AuditEventType.STAGE_SKIPPED_UPSTREAM_FAILURE,
                        "Skipped: upstream stage '" + node.id() + "' failed (degraded criticality, no safe-stop)");
            }
        }
    }

    private void rollback(WorkflowRun run) {
        List<StageNode> reverseOrder = new ArrayList<>(run.graph().allNodes());
        Collections.reverse(reverseOrder);
        for (StageNode node : reverseOrder) {
            if (run.statusOf(node.id()) == StageStatus.SUCCEEDED && node.rollbackHandler().isPresent()) {
                auditLogger.log(run.runId(), node.id(), AuditEventType.ROLLBACK_STARTED,
                        "Reverting effects of completed stage due to downstream blocking failure");
                try {
                    node.rollbackHandler().get().accept(run.context());
                    run.setStatus(node.id(), StageStatus.ROLLED_BACK);
                    metricsCollector.recordRollback(run.runId(), node.id());
                    auditLogger.log(run.runId(), node.id(), AuditEventType.ROLLBACK_COMPLETED, "Rollback succeeded");
                } catch (Exception e) {
                    auditLogger.log(run.runId(), node.id(), AuditEventType.ROLLBACK_COMPLETED, "Rollback FAILED: " + e.getMessage());
                }
            }
        }
    }

    private void finalizeIfDone(WorkflowRun run) {
        if (run.status() == RunStatus.HALTED) {
            run.markEnded();
            metricsCollector.endRun(run.runId(), RunStatus.HALTED);
            auditLogger.log(run.runId(), null, AuditEventType.RUN_HALTED, run.haltReason());
            return;
        }

        Collection<StageStatus> statuses = run.allStatuses().values();
        boolean anyAwaitingApproval = statuses.stream().anyMatch(s -> s == StageStatus.AWAITING_APPROVAL);
        if (anyAwaitingApproval) {
            run.setStatus(RunStatus.AWAITING_APPROVAL);
            return;
        }

        boolean anyUnresolved = statuses.stream().anyMatch(s ->
                s == StageStatus.PENDING || s == StageStatus.STALE
                        || s == StageStatus.RUNNING || s == StageStatus.RETRYING);
        if (anyUnresolved) {
            return; // more progress will happen on a subsequent advance() call
        }

        boolean anyFailed = statuses.stream().anyMatch(s -> s == StageStatus.FAILED);
        RunStatus finalStatus = anyFailed ? RunStatus.FAILED : RunStatus.COMPLETED;
        run.setStatus(finalStatus);
        run.markEnded();
        metricsCollector.endRun(run.runId(), finalStatus);
        auditLogger.log(run.runId(), null,
                finalStatus == RunStatus.COMPLETED ? AuditEventType.RUN_COMPLETED : AuditEventType.RUN_FAILED,
                "Final status: " + finalStatus);
    }

    private boolean isTerminalRunStatus(RunStatus status) {
        return status == RunStatus.HALTED || status == RunStatus.COMPLETED || status == RunStatus.FAILED;
    }

    private void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }
}
