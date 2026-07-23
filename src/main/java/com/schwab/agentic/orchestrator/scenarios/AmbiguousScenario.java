package com.schwab.agentic.orchestrator.scenarios;

import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;
import com.schwab.agentic.orchestrator.governance.PolicyEngine;
import com.schwab.agentic.orchestrator.governance.PolicyGate;
import com.schwab.agentic.orchestrator.graph.Criticality;
import com.schwab.agentic.orchestrator.graph.RetryPolicy;
import com.schwab.agentic.orchestrator.graph.StageNode;
import com.schwab.agentic.orchestrator.graph.WorkflowGraph;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Ambiguous scenario: "Make the analytics better." Deliberately vague so
 * the Requirements stage must detect the ambiguity, enumerate candidate
 * interpretations, and pause for a human to pick one (rather than silently
 * guessing). It then demonstrates, in order: dynamic re-planning (a
 * mid-implementation discovery invalidates the original design and
 * re-queues everything downstream of it), a policy-guardrail violation
 * that exhausts retries and is recovered via a fallback executor, and
 * finally a permanent, unrecoverable failure that triggers rollback of
 * completed stages and a safe-stop halt.
 *
 * Unlike the greenfield/brownfield scenarios, this one's artifacts are
 * intentionally synthetic/illustrative rather than real repository edits --
 * part of what it exists to demonstrate is a rejected, non-compliant
 * implementation attempt, which should never be allowed to touch the real
 * codebase in the first place.
 */
@Component
public class AmbiguousScenario implements ScenarioDefinition {

    public static final String ID = "ambiguous-analytics-improvement";
    private static final String RAW_REQUEST = "Make the analytics better.";

    private static final Pattern VAGUE_TERMS = Pattern.compile(
            "(?i)\\b(better|faster|nicer|improve|modern|robust|scalable)\\b");

    private static final String AMBIGUITY_REPORT = """
            Requirement text ("%s") contains vague/qualitative language with no measurable target.
            Three candidate interpretations were enumerated:

              A) Extend the analytics response with per-hour-of-day click distribution and a
                 week-over-week trend delta. Smallest safe increment; fits the existing data model.
              B) Real-time streaming analytics dashboard (WebSocket push to a live UI). Large scope,
                 new infrastructure (pub/sub), multi-week effort.
              C) Geo/device breakdown via a third-party IP-geolocation service. New external
                 dependency, new compliance review needed (IP -> location is quasi-PII).

            Recommendation: (A) -- smallest safe increment matching likely intent.
            Reply with A, B, or C to select an interpretation and let the pipeline proceed.
            """.formatted(RAW_REQUEST);

    private final PolicyEngine policyEngine;

    public AmbiguousScenario(PolicyEngine policyEngine) {
        this.policyEngine = policyEngine;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return "Ambiguous: \"Make the analytics better\"";
    }

    @Override
    public String rawRequest() {
        return RAW_REQUEST;
    }

    @Override
    public ExecutionContext newContext(String runId) {
        ExecutionContext ctx = new ExecutionContext(runId, ID);
        ctx.putAttribute("raw.request", RAW_REQUEST);
        boolean ambiguous = VAGUE_TERMS.matcher(RAW_REQUEST).find();
        ctx.putAttribute("ambiguity.detected", ambiguous);
        return ctx;
    }

    @Override
    public WorkflowGraph buildGraph(ExecutionContext ctx) {
        StageNode requirements = StageNode.builder("requirements", "Requirements Analysis")
                .executor(this::runRequirements)
                .requiresHumanApproval(AMBIGUITY_REPORT)
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode design = StageNode.builder("design", "Architecture & Design")
                .dependsOn("requirements")
                .executor(this::runDesign)
                .criticality(Criticality.BLOCKING)
                .rollbackHandler(c -> { /* synthetic artifact only; nothing real to undo */ })
                .build();

        StageNode implementation = StageNode.builder("implementation", "Implementation")
                .dependsOn("design")
                .executor(this::runImplementation)
                .fallback(this::runImplementationFallback)
                .exitGate(new PolicyGate("implementation", policyEngine))
                .retryPolicy(RetryPolicy.of(2, 150))
                .criticality(Criticality.BLOCKING)
                .rollbackHandler(c -> { /* synthetic artifact only; nothing real to undo */ })
                .build();

        StageNode testing = StageNode.builder("testing", "Testing")
                .dependsOn("implementation")
                .executor(this::runTesting)
                .retryPolicy(RetryPolicy.of(2, 150))
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode documentation = StageNode.builder("documentation", "Documentation")
                .dependsOn("implementation")
                .executor(this::runDocumentation)
                .criticality(Criticality.DEGRADED)
                .rollbackHandler(c -> { /* synthetic artifact only; nothing real to undo */ })
                .build();

        StageNode release = StageNode.builder("release", "Release Readiness")
                .dependsOn("testing", "documentation")
                .executor(this::runRelease)
                .criticality(Criticality.BLOCKING)
                .build();

        return WorkflowGraph.of(requirements, design, implementation, testing, documentation, release);
    }

    private StageResult runRequirements(ExecutionContext ctx) {
        String choice = ctx.getAttribute("approval.requirements.comment", "A");
        if (choice == null || choice.isBlank()) {
            choice = "A";
        }
        choice = choice.trim().toUpperCase();
        ctx.putAttribute("chosen.interpretation", choice);

        String spec = """
                # Requirement Specification: Analytics Improvement

                **Raw request:** %s
                **Ambiguity:** detected (vague qualitative term, no measurable target) -- see ambiguity-report.
                **Human-selected interpretation:** %s

                **Scope (interpretation A -- selected):** add per-hour-of-day click distribution and a
                week-over-week trend delta to the analytics response.
                """.formatted(RAW_REQUEST, choice);

        return StageResult.ok("Ambiguity resolved via human approval checkpoint; interpretation " + choice + " selected.",
                Map.of("requirement-spec.md", spec, "ambiguity-report.md", AMBIGUITY_REPORT));
    }

    private StageResult runDesign(ExecutionContext ctx) {
        boolean afterReplan = ctx.getAttribute("replan.done", false);
        String spec = afterReplan ? """
                # Design: Analytics Improvement (revised after mid-implementation discovery)

                Original plan: compute hour-of-day and week-over-week aggregates on read, directly
                against the click_event table.

                **Revised after implementation feedback:** raw click_event volume makes on-read
                aggregation too slow at scale. Design now includes a pre-aggregated hourly rollup
                table, refreshed on write, that the analytics endpoint reads from instead.
                """ : """
                # Design: Analytics Improvement

                Compute per-hour-of-day and week-over-week click aggregates directly from the existing
                click_event table at read time; no schema changes anticipated.
                """;
        return StageResult.ok(afterReplan
                        ? "Design revised to account for the aggregation-performance gap found during implementation."
                        : "Initial design: read-time aggregation, no schema changes.",
                Map.of("design-spec.md", spec));
    }

    private StageResult runImplementation(ExecutionContext ctx) {
        boolean replanAlreadyDone = ctx.getAttribute("replan.done", false);

        if (!replanAlreadyDone) {
            // Discovery pass: implementation surfaces new information that invalidates the
            // original design, triggering a dynamic re-plan of design and everything downstream.
            ctx.putAttribute("replan.done", true);
            String note = "While implementing hour-of-day aggregation, click_event table scans proved too " +
                    "slow for the p95 latency budget at current data volume -- a pre-aggregated rollup is " +
                    "required. This was not anticipated at design time.";
            return StageResult.okWithReplan(note, Map.of("implementation-note.md", note), Set.of("design"));
        }

        // Second pass, post re-plan: a naive first attempt at the rollup query uses raw string
        // concatenation -- an intentional policy violation to demonstrate guardrail enforcement.
        String badQuery = """
                String sql = "SELECT hour, COUNT(*) FROM click_event_rollup WHERE code = '" + request.getParameter("code") + "'";
                """;
        return StageResult.ok(
                "Implemented hourly-rollup-backed aggregation query.",
                Map.of("rollup-query.sql.txt", badQuery));
    }

    private StageResult runImplementationFallback(ExecutionContext ctx) {
        String compliantQuery = """
                @Query("SELECT r FROM ClickRollup r WHERE r.code = :code AND r.hour BETWEEN :from AND :to")
                List<ClickRollup> findRollup(@Param("code") String code, @Param("from") Instant from, @Param("to") Instant to);
                """;
        return StageResult.ok(
                "Primary implementation attempt was rejected twice by the no-raw-sql-concatenation policy. " +
                        "Fallback executor produced a parameterized-query version instead.",
                Map.of("rollup-query-compliant.txt", compliantQuery));
    }

    private StageResult runTesting(ExecutionContext ctx) {
        // Deterministic, intentional hard failure: no fallback is configured for this stage,
        // so exhausting retries here demonstrates the rollback + safe-stop path end to end.
        return StageResult.failed(
                "Load test: hourly-rollup aggregation query exceeds the 500ms p95 SLA at current data volume " +
                        "(no fallback defined for a performance regression -- requires engineering rework, " +
                        "not just a retry).",
                List.of());
    }

    private StageResult runDocumentation(ExecutionContext ctx) {
        String doc = "# Analytics Improvement (in progress)\n\nDraft docs for the hour-of-day / " +
                "week-over-week analytics enhancement. Not yet published pending a passing performance test.";
        return StageResult.ok("Draft documentation prepared in parallel with testing.",
                Map.of("analytics-improvement-draft.md", doc));
    }

    private StageResult runRelease(ExecutionContext ctx) {
        return StageResult.ok("Release readiness check.", Map.of("release-readiness.md", "Not reached in this run."));
    }
}
