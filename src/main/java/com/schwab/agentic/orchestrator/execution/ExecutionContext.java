package com.schwab.agentic.orchestrator.execution;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The shared "blackboard" a workflow run carries across every stage:
 * scenario input, per-stage results, arbitrary cross-stage attributes, and
 * the append-only decision lineage. This is what lets a later stage (e.g.
 * Release) reason about what an earlier stage (e.g. Requirements) decided
 * and why, instead of only seeing its immediate predecessor's output.
 */
public class ExecutionContext {

    private final String runId;
    private final String scenarioId;
    private final Instant createdAt = Instant.now();

    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private final Map<String, StageResult> results = new ConcurrentHashMap<>();
    private final List<Decision> lineage = new CopyOnWriteArrayList<>();

    public ExecutionContext(String runId, String scenarioId) {
        this.runId = runId;
        this.scenarioId = scenarioId;
    }

    public String runId() {
        return runId;
    }

    public String scenarioId() {
        return scenarioId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String key, T defaultValue) {
        return (T) attributes.getOrDefault(key, defaultValue);
    }

    public void putAttribute(String key, Object value) {
        attributes.put(key, value);
    }

    public Map<String, Object> attributes() {
        return attributes;
    }

    public StageResult getResult(String stageId) {
        return results.get(stageId);
    }

    public void putResult(String stageId, StageResult result) {
        results.put(stageId, result);
    }

    public Map<String, StageResult> allResults() {
        return results;
    }

    public void recordDecision(Decision decision) {
        lineage.add(decision);
    }

    public List<Decision> lineage() {
        return List.copyOf(lineage);
    }
}
