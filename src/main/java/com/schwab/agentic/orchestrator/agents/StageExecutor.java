package com.schwab.agentic.orchestrator.agents;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;

/**
 * The unit of "agent work" for one stage. Implementations in this package
 * are deterministic simulations of what an LLM-backed SDLC agent would
 * produce for that stage -- this keeps the orchestration engine itself
 * (the actual subject of this exercise) fully real, testable and
 * network/API-key free. Swapping in a real model call means implementing
 * this interface with an Anthropic API client; nothing else in the engine
 * needs to change.
 */
@FunctionalInterface
public interface StageExecutor {
    StageResult execute(ExecutionContext ctx) throws Exception;
}
