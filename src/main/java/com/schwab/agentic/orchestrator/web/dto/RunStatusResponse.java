package com.schwab.agentic.orchestrator.web.dto;

import com.schwab.agentic.orchestrator.execution.WorkflowRun;
import com.schwab.agentic.orchestrator.governance.ApprovalStatus;

import java.time.Instant;
import java.util.List;

public record RunStatusResponse(
        String runId,
        String scenarioId,
        String runStatus,
        String haltReason,
        Instant startedAt,
        Instant endedAt,
        List<StageView> stages,
        List<ApprovalView> pendingApprovals
) {
    public record StageView(String id, String displayName, String status, String failureReason) {
    }

    public record ApprovalView(String stageId, String reason, Instant requestedAt) {
    }

    public static RunStatusResponse from(WorkflowRun run) {
        List<StageView> stages = run.graph().allNodes().stream()
                .map(n -> new StageView(n.id(), n.displayName(), run.statusOf(n.id()).name(), run.failureReason(n.id())))
                .toList();

        List<ApprovalView> pending = run.allApprovals().values().stream()
                .filter(a -> a.status() == ApprovalStatus.PENDING)
                .map(a -> new ApprovalView(a.stageId(), a.reason(), a.requestedAt()))
                .toList();

        return new RunStatusResponse(
                run.runId(), run.scenarioId(), run.status().name(), run.haltReason(),
                run.startedAt(), run.endedAt(), stages, pending);
    }
}
