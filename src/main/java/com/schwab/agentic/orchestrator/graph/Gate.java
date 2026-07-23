package com.schwab.agentic.orchestrator.graph;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;

/**
 * A named, evaluable precondition (entry gate) or postcondition (exit gate)
 * on a stage node. Gates are the mechanism through which policy guardrails
 * and quality bars are enforced independently of stage business logic.
 */
public interface Gate {

    String name();

    GateOutcome evaluate(ExecutionContext ctx);

    static Gate always(String name) {
        return new Gate() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public GateOutcome evaluate(ExecutionContext ctx) {
                return GateOutcome.pass();
            }
        };
    }
}
