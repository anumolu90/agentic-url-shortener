package com.schwab.agentic.orchestrator.execution;

import java.time.Instant;
import java.util.List;

/**
 * One entry in the run's decision lineage: an immutable record of what an
 * agent (or the engine, or a human) decided, why, and what it consumed and
 * produced. This is what makes cross-stage context auditable rather than
 * just "whatever is in memory right now."
 */
public record Decision(
        Instant timestamp,
        String stage,
        String actor,
        String description,
        String rationale,
        List<String> inputRefs,
        List<String> outputRefs
) {
    public static Decision of(String stage, String actor, String description, String rationale,
                               List<String> inputRefs, List<String> outputRefs) {
        return new Decision(Instant.now(), stage, actor, description, rationale, inputRefs, outputRefs);
    }
}
