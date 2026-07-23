package com.schwab.agentic.orchestrator.graph;

/**
 * How the engine should react to a stage's permanent failure (retries and
 * fallback exhausted).
 *
 * BLOCKING  - halt the whole run (safe-stop) and roll back reversible,
 *             already-completed upstream stages.
 * DEGRADED  - mark this stage failed but let independent sibling branches
 *             continue; the run finishes as FAILED overall but partial,
 *             non-dependent work is preserved.
 */
public enum Criticality {
    BLOCKING,
    DEGRADED
}
