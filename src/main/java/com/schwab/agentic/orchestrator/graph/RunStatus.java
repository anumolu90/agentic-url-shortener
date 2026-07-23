package com.schwab.agentic.orchestrator.graph;

/** Lifecycle states of an entire workflow run (all stages combined). */
public enum RunStatus {
    RUNNING,
    AWAITING_APPROVAL,
    COMPLETED,
    HALTED,
    FAILED
}
