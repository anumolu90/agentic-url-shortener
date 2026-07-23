package com.schwab.agentic.orchestrator.execution;

import com.schwab.agentic.orchestrator.governance.ApprovalRequest;
import com.schwab.agentic.orchestrator.graph.RunStatus;
import com.schwab.agentic.orchestrator.graph.StageStatus;
import com.schwab.agentic.orchestrator.graph.WorkflowGraph;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Mutable runtime state for one execution of a {@link WorkflowGraph}. */
public class WorkflowRun {

    private final String runId;
    private final String scenarioId;
    private final WorkflowGraph graph;
    private final ExecutionContext context;
    private final Instant startedAt = Instant.now();

    private final Map<String, StageStatus> statuses = new ConcurrentHashMap<>();
    private final Map<String, String> lastFailureReason = new ConcurrentHashMap<>();
    private final Map<String, ApprovalRequest> approvals = new ConcurrentHashMap<>();

    private volatile RunStatus status = RunStatus.RUNNING;
    private volatile String haltReason;
    private volatile Instant endedAt;

    public WorkflowRun(String runId, String scenarioId, WorkflowGraph graph, ExecutionContext context) {
        this.runId = runId;
        this.scenarioId = scenarioId;
        this.graph = graph;
        this.context = context;
        graph.allNodes().forEach(n -> statuses.put(n.id(), StageStatus.PENDING));
    }

    public String runId() {
        return runId;
    }

    public String scenarioId() {
        return scenarioId;
    }

    public WorkflowGraph graph() {
        return graph;
    }

    public ExecutionContext context() {
        return context;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant endedAt() {
        return endedAt;
    }

    public void markEnded() {
        this.endedAt = Instant.now();
    }

    public StageStatus statusOf(String stageId) {
        return statuses.get(stageId);
    }

    public void setStatus(String stageId, StageStatus status) {
        statuses.put(stageId, status);
    }

    public Map<String, StageStatus> allStatuses() {
        return Map.copyOf(statuses);
    }

    public void setFailureReason(String stageId, String reason) {
        lastFailureReason.put(stageId, reason);
    }

    public String failureReason(String stageId) {
        return lastFailureReason.get(stageId);
    }

    public RunStatus status() {
        return status;
    }

    public void setStatus(RunStatus status) {
        this.status = status;
    }

    public String haltReason() {
        return haltReason;
    }

    public void setHaltReason(String haltReason) {
        this.haltReason = haltReason;
    }

    public ApprovalRequest approvalFor(String stageId) {
        return approvals.get(stageId);
    }

    public void putApproval(String stageId, ApprovalRequest request) {
        approvals.put(stageId, request);
    }

    public void clearApproval(String stageId) {
        approvals.remove(stageId);
    }

    public Map<String, ApprovalRequest> allApprovals() {
        return Map.copyOf(approvals);
    }
}
