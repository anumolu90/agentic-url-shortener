package com.schwab.agentic.orchestrator.scenarios;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.graph.WorkflowGraph;

/**
 * One of the three required demonstration scenarios (greenfield, brownfield,
 * ambiguous). Each builds its own six-stage SDLC graph and seeds the shared
 * context with whatever scenario-specific configuration its stage executors
 * read (e.g. simulated flakiness counters, the raw feature request text).
 */
public interface ScenarioDefinition {

    String id();

    String title();

    String rawRequest();

    ExecutionContext newContext(String runId);

    WorkflowGraph buildGraph(ExecutionContext ctx);
}
