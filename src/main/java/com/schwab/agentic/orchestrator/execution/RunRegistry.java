package com.schwab.agentic.orchestrator.execution;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory registry of runs this process has started, keyed by runId. */
@Component
public class RunRegistry {

    private final Map<String, WorkflowRun> runs = new ConcurrentHashMap<>();

    public void put(WorkflowRun run) {
        runs.put(run.runId(), run);
    }

    public WorkflowRun get(String runId) {
        WorkflowRun run = runs.get(runId);
        if (run == null) {
            throw new NoSuchElementException("Unknown run id: " + runId);
        }
        return run;
    }

    public List<WorkflowRun> all() {
        return List.copyOf(runs.values());
    }
}
