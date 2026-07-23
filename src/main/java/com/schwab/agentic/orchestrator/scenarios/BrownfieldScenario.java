package com.schwab.agentic.orchestrator.scenarios;

import com.schwab.agentic.orchestrator.agents.CodebaseScanner;
import com.schwab.agentic.orchestrator.agents.ProjectPaths;
import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;
import com.schwab.agentic.orchestrator.governance.PolicyEngine;
import com.schwab.agentic.orchestrator.governance.PolicyGate;
import com.schwab.agentic.orchestrator.graph.Criticality;
import com.schwab.agentic.orchestrator.graph.RetryPolicy;
import com.schwab.agentic.orchestrator.graph.StageNode;
import com.schwab.agentic.orchestrator.graph.WorkflowGraph;
import com.schwab.agentic.shortener.model.ShortUrl;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Brownfield scenario: bug report -- "the redirect endpoint returns the same
 * 404 for an unknown code and an expired one, so monitoring can't tell them
 * apart." Demonstrates real static-analysis codebase reasoning over the live
 * source tree, a human-approval checkpoint before touching the shared/
 * high-traffic redirect path, and bounded retry recovering from a simulated
 * transient test failure.
 */
@Component
public class BrownfieldScenario implements ScenarioDefinition {

    public static final String ID = "brownfield-expiry-fix";
    private static final String RAW_REQUEST =
            "Bug report: GET /{code} returns 404 for both an unknown short code and an expired one. " +
            "Monitoring can't distinguish 'never existed' from 'expired' traffic, which is masking how much " +
            "of our 404 rate is actually expired-link churn.";

    private final PolicyEngine policyEngine;
    private final ProjectPaths projectPaths;

    public BrownfieldScenario(PolicyEngine policyEngine, ProjectPaths projectPaths) {
        this.policyEngine = policyEngine;
        this.projectPaths = projectPaths;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return "Brownfield: distinguish expired vs missing short links";
    }

    @Override
    public String rawRequest() {
        return RAW_REQUEST;
    }

    @Override
    public ExecutionContext newContext(String runId) {
        ExecutionContext ctx = new ExecutionContext(runId, ID);
        ctx.putAttribute("raw.request", RAW_REQUEST);
        // Simulates one transient CI flake before the (real) assertions pass, to exercise bounded retry.
        ctx.putAttribute("simulate.testing.failuresBeforeSuccess", 1);
        return ctx;
    }

    @Override
    public WorkflowGraph buildGraph(ExecutionContext ctx) {
        StageNode requirements = StageNode.builder("requirements", "Requirements Analysis")
                .executor(this::runRequirements)
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode design = StageNode.builder("design", "Codebase Impact Analysis")
                .dependsOn("requirements")
                .executor(this::runDesign)
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode implementation = StageNode.builder("implementation", "Implementation")
                .dependsOn("design")
                .executor(this::runImplementation)
                .exitGate(new PolicyGate("implementation", policyEngine))
                .requiresHumanApproval("RedirectController.redirect(...) is the highest-traffic endpoint in " +
                        "the service. Please review the proposed change (distinguish 410 Gone from 404 Not " +
                        "Found) before it's applied.")
                .criticality(Criticality.BLOCKING)
                .rollbackHandler(c -> { /* logged only -- see docs/scenarios/brownfield.md */ })
                .build();

        StageNode testing = StageNode.builder("testing", "Testing")
                .dependsOn("implementation")
                .executor(this::runTesting)
                .retryPolicy(RetryPolicy.of(3, 200))
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode documentation = StageNode.builder("documentation", "Documentation")
                .dependsOn("testing")
                .executor(this::runDocumentation)
                .criticality(Criticality.DEGRADED)
                .build();

        StageNode release = StageNode.builder("release", "Release Readiness")
                .dependsOn("documentation")
                .executor(this::runRelease)
                .exitGate(new PolicyGate("release", policyEngine))
                .criticality(Criticality.BLOCKING)
                .build();

        return WorkflowGraph.of(requirements, design, implementation, testing, documentation, release);
    }

    private StageResult runRequirements(ExecutionContext ctx) {
        String spec = """
                # Requirement Specification: Expired vs Missing Link Disambiguation

                **Raw report:** %s

                **Normalized problem:** `resolve(code)` and `RedirectController` currently surface both
                "no such code" and "code exists but is expired" as the same 404, discarding information the
                service already has (ShortUrl.expiresAt).

                **Acceptance criteria**
                - Expired, previously-valid codes return 410 Gone.
                - Unknown codes continue to return 404 Not Found.
                - No change to the redirect endpoint's happy-path behavior or latency profile.
                """.formatted(RAW_REQUEST);
        return StageResult.ok("Bug normalized into a concrete, testable acceptance criterion.",
                Map.of("requirement-spec.md", spec));
    }

    private StageResult runDesign(ExecutionContext ctx) {
        List<CodebaseScanner.Hit> hits = CodebaseScanner.scan(projectPaths.shortenerSourceRoot(),
                List.of("ShortUrlNotFoundException", "ShortUrlExpiredException", "isExpired", "resolve("));

        StringBuilder report = new StringBuilder("# Codebase Impact Analysis\n\n");
        report.append("Static scan of `src/main/java/.../shortener` for symbols relevant to the bug report:\n\n");
        if (hits.isEmpty()) {
            report.append("_No matches found -- scan path unavailable in this environment._\n");
        }
        for (CodebaseScanner.Hit hit : hits) {
            report.append("## ").append(hit.relativePath()).append("\n");
            for (String line : hit.matchedLines()) {
                report.append("- `").append(line).append("`\n");
            }
            report.append("\n");
        }
        report.append("**Impacted modules:** RedirectController (web), ShortUrlService (service), " +
                "ShortUrlExpiredException/ShortUrlNotFoundException (exception mapping), " +
                "GlobalExceptionHandler (HTTP status mapping).\n\n");
        report.append("**Risk:** RedirectController is on the hot path for every short-link click; " +
                "flagged for mandatory human approval before implementation.\n");

        return StageResult.ok("Impact analysis grounded in a live scan of the actual source tree (" + hits.size()
                        + " file(s) matched).",
                Map.of("impact-analysis.md", report.toString()));
    }

    private StageResult runImplementation(ExecutionContext ctx) {
        Map<String, String> artifacts = new LinkedHashMap<>();
        artifacts.putAll(readRealFile("RedirectController.java", "web/RedirectController.java"));
        artifacts.putAll(readRealFile("ShortUrlService.java", "service/ShortUrlService.java"));
        artifacts.putAll(readRealFile("GlobalExceptionHandler.java", "web/GlobalExceptionHandler.java"));
        return StageResult.ok(
                "Applied: ShortUrl.isExpired() checked in ShortUrlService.resolve(), throwing a distinct " +
                        "ShortUrlExpiredException that GlobalExceptionHandler maps to 410 Gone, separate from " +
                        "ShortUrlNotFoundException's 404. Artifacts below are the real production source now " +
                        "in the repository.",
                artifacts);
    }

    private Map<String, String> readRealFile(String artifactName, String relativeToShortener) {
        Path path = projectPaths.shortenerSourceRoot().resolve(relativeToShortener);
        try {
            return Map.of(artifactName, Files.readString(path));
        } catch (IOException e) {
            return Map.of(artifactName, "(unable to read " + path + ": " + e.getMessage() + ")");
        }
    }

    private StageResult runTesting(ExecutionContext ctx) {
        int remaining = ctx.getAttribute("simulate.testing.failuresBeforeSuccess", 0);
        if (remaining > 0) {
            ctx.putAttribute("simulate.testing.failuresBeforeSuccess", remaining - 1);
            return StageResult.failed(
                    "Flaky integration run: transient H2 file-lock contention under parallel test execution " +
                            "(simulated transient infra failure; expected to clear on retry).",
                    List.of());
        }

        StringBuilder report = new StringBuilder("# Expiry Handling -- Test Report\n\n");
        Instant now = Instant.now();

        ShortUrl neverExpires = new ShortUrl("neverex", "https://example.com/a", "hash1", false, now, null);
        ShortUrl notYetExpired = new ShortUrl("future1", "https://example.com/b", "hash2", false, now, now.plus(1, ChronoUnit.HOURS));
        ShortUrl alreadyExpired = new ShortUrl("past001", "https://example.com/c", "hash3", false, now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS));

        boolean t1 = !neverExpires.isExpired(now);
        boolean t2 = !notYetExpired.isExpired(now);
        boolean t3 = alreadyExpired.isExpired(now);

        report.append("- No-expiry link never reports expired: ").append(t1 ? "PASS" : "FAIL").append("\n");
        report.append("- Future-expiry link not yet expired: ").append(t2 ? "PASS" : "FAIL").append("\n");
        report.append("- Past-expiry link reports expired: ").append(t3 ? "PASS" : "FAIL").append("\n");
        report.append("- See RedirectControllerIT.java for the full HTTP-level 410-vs-404 integration coverage.\n");

        if (!(t1 && t2 && t3)) {
            return StageResult.failed("Expiry domain-logic assertions failed", List.of());
        }
        return StageResult.ok("Domain-logic assertions passed after one simulated transient retry.",
                Map.of("expiry-test-report.md", report.toString()));
    }

    private StageResult runDocumentation(ExecutionContext ctx) {
        String doc = """
                # Fix: Expired vs Missing Short Links

                _Generated by the agentic documentation stage on %s._

                `GET /{code}` now returns:
                - `410 Gone` if the code existed but its TTL has elapsed.
                - `404 Not Found` if the code never existed (or was deactivated).

                This lets monitoring separate "expired-link churn" from genuine broken/unknown links.
                """.formatted(Instant.now());

        Path docPath = projectPaths.resolve("docs/features/expiry-handling.md");
        try {
            Files.createDirectories(docPath.getParent());
            Files.writeString(docPath, doc);
        } catch (IOException e) {
            return StageResult.failed("Failed to write documentation file: " + e.getMessage(), List.of());
        }
        return StageResult.ok("Wrote docs/features/expiry-handling.md", Map.of("expiry-handling.md", doc));
    }

    private StageResult runRelease(ExecutionContext ctx) {
        String report = """
                # Release Readiness: Expiry Handling Fix

                - Tests: PASS (after 1 simulated transient retry -- see MTTR metric for this stage)
                - Documentation: PRESENT
                - Policy guardrails: no secrets, no raw SQL, no unresolved placeholder markers
                - Human approval: obtained prior to implementation (high-traffic endpoint change)

                Approved for release.
                """;
        return StageResult.ok("Release readiness report compiled; all gates green.",
                Map.of("release-readiness.md", report));
    }
}
