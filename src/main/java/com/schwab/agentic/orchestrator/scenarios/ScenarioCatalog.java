package com.schwab.agentic.orchestrator.scenarios;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Registry of the demonstration scenarios available to trigger via the REST API. */
@Component
public class ScenarioCatalog {

    private final Map<String, ScenarioDefinition> byId = new LinkedHashMap<>();

    public ScenarioCatalog(List<ScenarioDefinition> scenarios) {
        for (ScenarioDefinition s : scenarios) {
            byId.put(s.id(), s);
        }
    }

    public ScenarioDefinition get(String id) {
        ScenarioDefinition s = byId.get(id);
        if (s == null) {
            throw new NoSuchElementException("Unknown scenario id: " + id);
        }
        return s;
    }

    public List<ScenarioDefinition> all() {
        return List.copyOf(byId.values());
    }
}
