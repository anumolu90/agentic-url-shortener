package com.schwab.agentic.orchestrator.governance;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyEngineTest {

    private final PolicyEngine policyEngine = new PolicyEngine();
    private final ExecutionContext ctx = new ExecutionContext("run", "scenario");

    @Test
    void cleanArtifactHasNoViolations() {
        StageResult result = StageResult.ok("ok", Map.of("file.java", "public class Foo { void bar() {} }"));
        assertThat(policyEngine.evaluate("stage", ctx, result)).isEmpty();
    }

    @Test
    void detectsHardcodedApiKey() {
        StageResult result = StageResult.ok("ok",
                Map.of("config.txt", "api_key=\"ABCDEFGHIJKLMNOPQRSTUVWXYZ0123\""));
        assertThat(policyEngine.evaluate("stage", ctx, result))
                .anyMatch(v -> v.contains("secret"));
    }

    @Test
    void detectsRawSqlConcatenation() {
        StageResult result = StageResult.ok("ok",
                Map.of("query.txt", "String sql = \"SELECT * FROM users WHERE id = \" + request.getParameter(\"id\");"));
        assertThat(policyEngine.evaluate("stage", ctx, result))
                .anyMatch(v -> v.contains("SQL"));
    }

    @Test
    void detectsUnresolvedTodoMarker() {
        StageResult result = StageResult.ok("ok", Map.of("code.java", "// TODO: handle edge case"));
        assertThat(policyEngine.evaluate("stage", ctx, result))
                .anyMatch(v -> v.contains("TODO"));
    }

    @Test
    void policyGatePassesForCleanResult() {
        ctx.putResult("stage", StageResult.ok("ok", Map.of("file.java", "clean code")));
        PolicyGate gate = new PolicyGate("stage", policyEngine);
        assertThat(gate.evaluate(ctx).passed()).isTrue();
    }

    @Test
    void policyGateFailsForViolatingResult() {
        ctx.putResult("stage", StageResult.ok("ok", Map.of("code.java", "// FIXME later")));
        PolicyGate gate = new PolicyGate("stage", policyEngine);
        assertThat(gate.evaluate(ctx).passed()).isFalse();
    }
}
