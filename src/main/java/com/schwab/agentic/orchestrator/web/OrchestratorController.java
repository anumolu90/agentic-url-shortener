package com.schwab.agentic.orchestrator.web;

import com.schwab.agentic.orchestrator.execution.Decision;
import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.RunRegistry;
import com.schwab.agentic.orchestrator.execution.WorkflowEngine;
import com.schwab.agentic.orchestrator.execution.WorkflowRun;
import com.schwab.agentic.orchestrator.governance.ApprovalStatus;
import com.schwab.agentic.orchestrator.graph.WorkflowGraph;
import com.schwab.agentic.orchestrator.observability.AggregateMetricsSnapshot;
import com.schwab.agentic.orchestrator.observability.AuditEvent;
import com.schwab.agentic.orchestrator.observability.AuditLogger;
import com.schwab.agentic.orchestrator.observability.MetricsCollector;
import com.schwab.agentic.orchestrator.scenarios.ScenarioCatalog;
import com.schwab.agentic.orchestrator.scenarios.ScenarioDefinition;
import com.schwab.agentic.orchestrator.web.dto.ApprovalDecisionRequest;
import com.schwab.agentic.orchestrator.web.dto.RunMetricsResponse;
import com.schwab.agentic.orchestrator.web.dto.RunStatusResponse;
import com.schwab.agentic.orchestrator.web.dto.TriggerRunRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Operator/control-plane API for the SDLC orchestrator: trigger a scenario
 * run, inspect its live state, resolve human-approval checkpoints, and pull
 * the audit trail / decision lineage / reliability metrics for a run (or
 * aggregated across all runs).
 */
@RestController
@RequestMapping("/orchestrator")
public class OrchestratorController {

    private final ScenarioCatalog scenarioCatalog;
    private final WorkflowEngine engine;
    private final RunRegistry runRegistry;
    private final AuditLogger auditLogger;
    private final MetricsCollector metricsCollector;

    public OrchestratorController(ScenarioCatalog scenarioCatalog, WorkflowEngine engine, RunRegistry runRegistry,
                                   AuditLogger auditLogger, MetricsCollector metricsCollector) {
        this.scenarioCatalog = scenarioCatalog;
        this.engine = engine;
        this.runRegistry = runRegistry;
        this.auditLogger = auditLogger;
        this.metricsCollector = metricsCollector;
    }

    @GetMapping("/scenarios")
    public List<Map<String, String>> scenarios() {
        return scenarioCatalog.all().stream()
                .map(s -> Map.of("id", s.id(), "title", s.title(), "rawRequest", s.rawRequest()))
                .toList();
    }

    @PostMapping("/runs")
    public ResponseEntity<RunStatusResponse> triggerRun(@Valid @RequestBody TriggerRunRequest request) {
        ScenarioDefinition scenario = scenarioCatalog.get(request.scenarioId());
        String runId = scenario.id() + "-" + UUID.randomUUID().toString().substring(0, 8);
        ExecutionContext ctx = scenario.newContext(runId);
        WorkflowGraph graph = scenario.buildGraph(ctx);
        WorkflowRun run = engine.start(runId, scenario.id(), graph, ctx);
        runRegistry.put(run);
        return ResponseEntity.ok(RunStatusResponse.from(run));
    }

    @GetMapping("/runs")
    public List<RunStatusResponse> allRuns() {
        return runRegistry.all().stream().map(RunStatusResponse::from).toList();
    }

    @GetMapping("/runs/{runId}")
    public RunStatusResponse getRun(@PathVariable String runId) {
        return RunStatusResponse.from(runRegistry.get(runId));
    }

    @PostMapping("/runs/{runId}/approvals/{stageId}")
    public RunStatusResponse decideApproval(@PathVariable String runId, @PathVariable String stageId,
                                             @Valid @RequestBody ApprovalDecisionRequest request) {
        WorkflowRun run = runRegistry.get(runId);
        ApprovalStatus decision = ApprovalStatus.valueOf(request.decision().toUpperCase());
        engine.submitApproval(run, stageId, decision, request.approver(), request.comment());
        return RunStatusResponse.from(run);
    }

    @GetMapping("/runs/{runId}/audit")
    public List<AuditEvent> audit(@PathVariable String runId) {
        runRegistry.get(runId); // 404 if unknown
        return auditLogger.eventsFor(runId);
    }

    @GetMapping("/runs/{runId}/lineage")
    public List<Decision> lineage(@PathVariable String runId) {
        return runRegistry.get(runId).context().lineage();
    }

    @GetMapping("/runs/{runId}/metrics")
    public RunMetricsResponse runMetrics(@PathVariable String runId) {
        runRegistry.get(runId); // 404 if unknown
        return RunMetricsResponse.from(metricsCollector.snapshot(runId));
    }

    @GetMapping("/metrics")
    public AggregateMetricsSnapshot aggregateMetrics() {
        return metricsCollector.aggregate();
    }
}
