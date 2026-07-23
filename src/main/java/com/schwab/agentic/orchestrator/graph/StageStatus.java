package com.schwab.agentic.orchestrator.graph;

/** Lifecycle states of a single stage node within one workflow run. */
public enum StageStatus {
    PENDING,
    READY,
    RUNNING,
    AWAITING_APPROVAL,
    RETRYING,
    SUCCEEDED,
    FAILED,
    ROLLED_BACK,
    SKIPPED,
    STALE
}
