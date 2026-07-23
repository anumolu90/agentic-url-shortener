package com.schwab.agentic.orchestrator.graph;

import com.schwab.agentic.orchestrator.agents.StageExecutor;
import com.schwab.agentic.orchestrator.execution.ExecutionContext;

import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * A single node in the SDLC dependency graph: what it depends on, what
 * gates it must clear on entry/exit, how it may be retried, what happens
 * if it fails permanently, and whether a human must sign off before it runs.
 */
public class StageNode {

    private final String id;
    private final String displayName;
    private final Set<String> dependsOn;
    private final StageExecutor executor;
    private final Gate entryGate;
    private final Gate exitGate;
    private final RetryPolicy retryPolicy;
    private final Criticality criticality;
    private final boolean requiresHumanApproval;
    private final String approvalReason;
    private final StageExecutor fallback;
    private final Consumer<ExecutionContext> rollbackHandler;

    private StageNode(Builder b) {
        this.id = b.id;
        this.displayName = b.displayName;
        this.dependsOn = Set.copyOf(b.dependsOn);
        this.executor = b.executor;
        this.entryGate = b.entryGate != null ? b.entryGate : Gate.always(b.id + "-entry");
        this.exitGate = b.exitGate != null ? b.exitGate : Gate.always(b.id + "-exit");
        this.retryPolicy = b.retryPolicy != null ? b.retryPolicy : RetryPolicy.none();
        this.criticality = b.criticality;
        this.requiresHumanApproval = b.requiresHumanApproval;
        this.approvalReason = b.approvalReason;
        this.fallback = b.fallback;
        this.rollbackHandler = b.rollbackHandler;
    }

    public static Builder builder(String id, String displayName) {
        return new Builder(id, displayName);
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public Set<String> dependsOn() {
        return dependsOn;
    }

    public StageExecutor executor() {
        return executor;
    }

    public Gate entryGate() {
        return entryGate;
    }

    public Gate exitGate() {
        return exitGate;
    }

    public RetryPolicy retryPolicy() {
        return retryPolicy;
    }

    public Criticality criticality() {
        return criticality;
    }

    public boolean requiresHumanApproval() {
        return requiresHumanApproval;
    }

    public String approvalReason() {
        return approvalReason;
    }

    public Optional<StageExecutor> fallback() {
        return Optional.ofNullable(fallback);
    }

    public Optional<Consumer<ExecutionContext>> rollbackHandler() {
        return Optional.ofNullable(rollbackHandler);
    }

    public static final class Builder {
        private final String id;
        private final String displayName;
        private Set<String> dependsOn = Set.of();
        private StageExecutor executor;
        private Gate entryGate;
        private Gate exitGate;
        private RetryPolicy retryPolicy;
        private Criticality criticality = Criticality.BLOCKING;
        private boolean requiresHumanApproval = false;
        private String approvalReason;
        private StageExecutor fallback;
        private Consumer<ExecutionContext> rollbackHandler;

        private Builder(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public Builder dependsOn(String... ids) {
            this.dependsOn = Set.of(ids);
            return this;
        }

        public Builder executor(StageExecutor executor) {
            this.executor = executor;
            return this;
        }

        public Builder entryGate(Gate gate) {
            this.entryGate = gate;
            return this;
        }

        public Builder exitGate(Gate gate) {
            this.exitGate = gate;
            return this;
        }

        public Builder retryPolicy(RetryPolicy retryPolicy) {
            this.retryPolicy = retryPolicy;
            return this;
        }

        public Builder criticality(Criticality criticality) {
            this.criticality = criticality;
            return this;
        }

        public Builder requiresHumanApproval(String reason) {
            this.requiresHumanApproval = true;
            this.approvalReason = reason;
            return this;
        }

        public Builder fallback(StageExecutor fallback) {
            this.fallback = fallback;
            return this;
        }

        public Builder rollbackHandler(Consumer<ExecutionContext> rollbackHandler) {
            this.rollbackHandler = rollbackHandler;
            return this;
        }

        public StageNode build() {
            if (executor == null) {
                throw new IllegalStateException("Stage " + id + " has no executor");
            }
            return new StageNode(this);
        }
    }
}
