package com.schwab.agentic.orchestrator.governance;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;

import java.util.List;

/**
 * A single, independently-testable governance rule (security, compliance,
 * or change-control). Rules see the stage id, the shared context, and the
 * candidate result the stage just produced, and return zero or more
 * human-readable violation descriptions (empty = the rule is satisfied).
 */
public interface PolicyRule {
    String name();

    List<String> evaluate(String stageId, ExecutionContext ctx, StageResult result);
}
