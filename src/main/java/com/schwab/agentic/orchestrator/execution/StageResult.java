package com.schwab.agentic.orchestrator.execution;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Output artifact of a single stage attempt.
 *
 * @param success        whether the stage's own logic considers itself successful
 *                        (the exit gate can still veto this)
 * @param artifacts       named artifacts produced (file paths, doc text, spec text...)
 * @param notes           human-readable summary of what happened
 * @param policyFindings  any guardrail concerns the stage itself surfaced
 * @param triggersReplan  true if this stage's output invalidates assumptions
 *                        made by already-completed downstream stages
 * @param replanTargets   stage ids to invalidate (mark STALE) if triggersReplan
 */
public record StageResult(
        boolean success,
        Map<String, String> artifacts,
        String notes,
        List<String> policyFindings,
        boolean triggersReplan,
        Set<String> replanTargets
) {
    public static StageResult ok(String notes, Map<String, String> artifacts) {
        return new StageResult(true, artifacts, notes, List.of(), false, Set.of());
    }

    public static StageResult okWithReplan(String notes, Map<String, String> artifacts, Set<String> replanTargets) {
        return new StageResult(true, artifacts, notes, List.of(), true, replanTargets);
    }

    public static StageResult failed(String notes, List<String> policyFindings) {
        return new StageResult(false, Map.of(), notes, policyFindings, false, Set.of());
    }
}
