package com.schwab.agentic.orchestrator.graph;

import com.schwab.agentic.orchestrator.execution.StageResult;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphTest {

    private StageNode node(String id, String... deps) {
        return StageNode.builder(id, id)
                .dependsOn(deps)
                .executor(ctx -> StageResult.ok("ok", Map.of()))
                .build();
    }

    @Test
    void rejectsCycles() {
        StageNode a = StageNode.builder("a", "a").dependsOn("b")
                .executor(ctx -> StageResult.ok("ok", Map.of())).build();
        StageNode b = StageNode.builder("b", "b").dependsOn("a")
                .executor(ctx -> StageResult.ok("ok", Map.of())).build();

        assertThatThrownBy(() -> WorkflowGraph.of(a, b))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Cycle");
    }

    @Test
    void rejectsUnknownDependency() {
        StageNode a = node("a", "nonexistent");
        assertThatThrownBy(() -> WorkflowGraph.of(a))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown stage");
    }

    @Test
    void rejectsDuplicateIds() {
        StageNode a1 = node("a");
        StageNode a2 = node("a");
        assertThatThrownBy(() -> WorkflowGraph.of(a1, a2))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void computesTransitiveDependents() {
        StageNode a = node("a");
        StageNode b = node("b", "a");
        StageNode c = node("c", "b");
        StageNode d = node("d", "a");
        WorkflowGraph graph = WorkflowGraph.of(a, b, c, d);

        assertThat(graph.transitiveDependents("a")).containsExactlyInAnyOrder("b", "c", "d");
        assertThat(graph.transitiveDependents("c")).isEmpty();
    }

    @Test
    void nodeLookupThrowsForUnknownId() {
        WorkflowGraph graph = WorkflowGraph.of(node("a"));
        assertThatThrownBy(() -> graph.node("nope")).isInstanceOf(java.util.NoSuchElementException.class);
    }
}
