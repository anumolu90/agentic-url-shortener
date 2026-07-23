package com.schwab.agentic.orchestrator.governance;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;
import com.schwab.agentic.orchestrator.graph.Gate;
import com.schwab.agentic.orchestrator.graph.GateOutcome;

/**
 * Exit gate that runs the shared {@link PolicyEngine} rule set against the
 * stage result the engine just stored for {@code stageId}. Wired onto a
 * stage's exit gate, this is what turns "policy guardrails" from a
 * suggestion into an enforced release blocker.
 */
public class PolicyGate implements Gate {

    private final String stageId;
    private final PolicyEngine policyEngine;

    public PolicyGate(String stageId, PolicyEngine policyEngine) {
        this.stageId = stageId;
        this.policyEngine = policyEngine;
    }

    @Override
    public String name() {
        return stageId + "-policy-guardrails";
    }

    @Override
    public GateOutcome evaluate(ExecutionContext ctx) {
        StageResult result = ctx.getResult(stageId);
        if (result == null) {
            return GateOutcome.fail("No result recorded for stage " + stageId);
        }
        var violations = policyEngine.evaluate(stageId, ctx, result);
        if (violations.isEmpty()) {
            return GateOutcome.pass("No policy violations");
        }
        return GateOutcome.fail(String.join("; ", violations));
    }
}
