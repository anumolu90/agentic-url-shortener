package com.schwab.agentic.orchestrator.graph;

import java.util.*;

/**
 * An explicit, validated DAG of {@link StageNode}s. Validates acyclicity at
 * construction time so a malformed scenario definition fails fast instead of
 * deadlocking at runtime.
 */
public class WorkflowGraph {

    private final Map<String, StageNode> nodes;

    private WorkflowGraph(Map<String, StageNode> nodes) {
        this.nodes = nodes;
        validateDependenciesExist();
        validateAcyclic();
    }

    public static WorkflowGraph of(StageNode... nodes) {
        Map<String, StageNode> map = new LinkedHashMap<>();
        for (StageNode n : nodes) {
            if (map.put(n.id(), n) != null) {
                throw new IllegalArgumentException("Duplicate stage id: " + n.id());
            }
        }
        return new WorkflowGraph(map);
    }

    public StageNode node(String id) {
        StageNode n = nodes.get(id);
        if (n == null) {
            throw new NoSuchElementException("Unknown stage id: " + id);
        }
        return n;
    }

    public Collection<StageNode> allNodes() {
        return nodes.values();
    }

    public Set<String> ids() {
        return nodes.keySet();
    }

    /** All ids that transitively depend on the given id (used for cascading invalidation/skip). */
    public Set<String> transitiveDependents(String id) {
        Set<String> result = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(id);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (StageNode n : nodes.values()) {
                if (n.dependsOn().contains(current) && result.add(n.id())) {
                    queue.add(n.id());
                }
            }
        }
        return result;
    }

    private void validateDependenciesExist() {
        for (StageNode n : nodes.values()) {
            for (String dep : n.dependsOn()) {
                if (!nodes.containsKey(dep)) {
                    throw new IllegalArgumentException("Stage " + n.id() + " depends on unknown stage " + dep);
                }
            }
        }
    }

    private void validateAcyclic() {
        Map<String, Integer> state = new HashMap<>(); // 0=unvisited,1=visiting,2=done
        for (String id : nodes.keySet()) {
            if (state.getOrDefault(id, 0) == 0 && hasCycle(id, state)) {
                throw new IllegalArgumentException("Cycle detected in workflow graph involving stage: " + id);
            }
        }
    }

    private boolean hasCycle(String id, Map<String, Integer> state) {
        state.put(id, 1);
        for (String dep : nodes.get(id).dependsOn()) {
            int depState = state.getOrDefault(dep, 0);
            if (depState == 1) {
                return true;
            }
            if (depState == 0 && hasCycle(dep, state)) {
                return true;
            }
        }
        state.put(id, 2);
        return false;
    }
}
