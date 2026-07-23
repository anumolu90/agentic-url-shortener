package com.schwab.agentic.orchestrator.governance;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Baseline security/compliance/change-control guardrails applied as exit
 * gates on stage output. These run for every scenario regardless of which
 * agent produced the artifact -- governance is not opt-in per stage.
 */
@Component
public class PolicyEngine {

    private static final List<Pattern> SECRET_PATTERNS = List.of(
            Pattern.compile("(?i)api[_-]?key\\s*[=:]\\s*['\"]?[A-Za-z0-9]{16,}"),
            Pattern.compile("(?i)password\\s*[=:]\\s*['\"]?\\S{4,}"),
            Pattern.compile("-----BEGIN (RSA |EC )?PRIVATE KEY-----"),
            Pattern.compile("AKIA[0-9A-Z]{16}")
    );

    private static final Pattern RAW_SQL_CONCAT = Pattern.compile(
            "(?i)(SELECT|INSERT|UPDATE|DELETE)\\b.*\\+\\s*(request|input|param|userInput)");

    private final List<PolicyRule> rules = List.of(
            new PolicyRule() {
                public String name() {
                    return "no-hardcoded-secrets";
                }

                public List<String> evaluate(String stageId, ExecutionContext ctx, StageResult result) {
                    List<String> violations = new ArrayList<>();
                    for (var entry : result.artifacts().entrySet()) {
                        for (Pattern p : SECRET_PATTERNS) {
                            if (p.matcher(entry.getValue()).find()) {
                                violations.add("Possible hardcoded secret detected in artifact '" + entry.getKey() + "'");
                            }
                        }
                    }
                    return violations;
                }
            },
            new PolicyRule() {
                public String name() {
                    return "no-raw-sql-concatenation";
                }

                public List<String> evaluate(String stageId, ExecutionContext ctx, StageResult result) {
                    List<String> violations = new ArrayList<>();
                    for (var entry : result.artifacts().entrySet()) {
                        if (RAW_SQL_CONCAT.matcher(entry.getValue()).find()) {
                            violations.add("Raw SQL string concatenation (SQL-injection risk) in artifact '"
                                    + entry.getKey() + "' -- use parameterized queries");
                        }
                    }
                    return violations;
                }
            },
            new PolicyRule() {
                public String name() {
                    return "no-unresolved-markers";
                }

                public List<String> evaluate(String stageId, ExecutionContext ctx, StageResult result) {
                    List<String> violations = new ArrayList<>();
                    for (var entry : result.artifacts().entrySet()) {
                        if (entry.getValue().contains("TODO") || entry.getValue().contains("FIXME")) {
                            violations.add("Unresolved TODO/FIXME marker left in artifact '" + entry.getKey() + "'");
                        }
                    }
                    return violations;
                }
            }
    );

    public List<String> evaluate(String stageId, ExecutionContext ctx, StageResult result) {
        List<String> all = new ArrayList<>();
        for (PolicyRule rule : rules) {
            all.addAll(rule.evaluate(stageId, ctx, result));
        }
        return all;
    }
}
