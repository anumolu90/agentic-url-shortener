package com.schwab.agentic.orchestrator.graph;

public record GateOutcome(boolean passed, String reason) {

    public static GateOutcome pass() {
        return new GateOutcome(true, "ok");
    }

    public static GateOutcome pass(String reason) {
        return new GateOutcome(true, reason);
    }

    public static GateOutcome fail(String reason) {
        return new GateOutcome(false, reason);
    }
}
