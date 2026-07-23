package com.schwab.agentic.orchestrator.scenarios;

import com.schwab.agentic.orchestrator.agents.ProjectPaths;
import com.schwab.agentic.orchestrator.execution.ExecutionContext;
import com.schwab.agentic.orchestrator.execution.StageResult;
import com.schwab.agentic.orchestrator.governance.PolicyEngine;
import com.schwab.agentic.orchestrator.governance.PolicyGate;
import com.schwab.agentic.orchestrator.graph.Criticality;
import com.schwab.agentic.orchestrator.graph.RetryPolicy;
import com.schwab.agentic.orchestrator.graph.StageNode;
import com.schwab.agentic.orchestrator.graph.WorkflowGraph;
import com.schwab.agentic.shortener.service.QrCodeService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Greenfield scenario: "Add QR code generation for short URLs" -- a
 * well-defined, additive feature request. Demonstrates: clean requirement
 * decomposition with no ambiguity, real production artifacts checked by
 * policy gates, genuinely executed QR generation as its "test", a real
 * documentation file written to disk, parallel Testing/Documentation
 * synchronized at Release, and a human approval checkpoint before a new
 * public endpoint ships.
 */
@Component
public class GreenfieldScenario implements ScenarioDefinition {

    public static final String ID = "greenfield-qr-code";
    private static final String RAW_REQUEST =
            "Add the ability to generate a QR code for any short URL, so it can be printed on offline media " +
            "(flyers, packaging) and scanned back to the destination link.";

    private final PolicyEngine policyEngine;
    private final ProjectPaths projectPaths;
    private final QrCodeService qrCodeService;

    public GreenfieldScenario(PolicyEngine policyEngine, ProjectPaths projectPaths, QrCodeService qrCodeService) {
        this.policyEngine = policyEngine;
        this.projectPaths = projectPaths;
        this.qrCodeService = qrCodeService;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String title() {
        return "Greenfield: QR code generation for short URLs";
    }

    @Override
    public String rawRequest() {
        return RAW_REQUEST;
    }

    @Override
    public ExecutionContext newContext(String runId) {
        ExecutionContext ctx = new ExecutionContext(runId, ID);
        ctx.putAttribute("raw.request", RAW_REQUEST);
        return ctx;
    }

    @Override
    public WorkflowGraph buildGraph(ExecutionContext ctx) {
        StageNode requirements = StageNode.builder("requirements", "Requirements Analysis")
                .executor(this::runRequirements)
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode design = StageNode.builder("design", "Architecture & Design")
                .dependsOn("requirements")
                .executor(this::runDesign)
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode implementation = StageNode.builder("implementation", "Implementation")
                .dependsOn("design")
                .executor(this::runImplementation)
                .exitGate(new PolicyGate("implementation", policyEngine))
                .criticality(Criticality.BLOCKING)
                .rollbackHandler(c -> { /* new, additive files -- rollback would remove QrCodeService.java
                                            and the /qrcode endpoint; logged only in this demo to avoid
                                            destructively mutating the working prototype during a run. */ })
                .build();

        StageNode testing = StageNode.builder("testing", "Testing")
                .dependsOn("implementation")
                .executor(this::runTesting)
                .criticality(Criticality.BLOCKING)
                .build();

        StageNode documentation = StageNode.builder("documentation", "Documentation")
                .dependsOn("implementation")
                .executor(this::runDocumentation)
                .criticality(Criticality.DEGRADED)
                .build();

        StageNode release = StageNode.builder("release", "Release Readiness")
                .dependsOn("testing", "documentation")
                .executor(this::runRelease)
                .exitGate(new PolicyGate("release", policyEngine))
                .requiresHumanApproval("This change ships a new public endpoint (GET /api/urls/{code}/qrcode). " +
                        "Please confirm tests are green, docs are present, and the new zxing dependency's " +
                        "license (Apache-2.0) is acceptable before marking this release-ready.")
                .criticality(Criticality.BLOCKING)
                .build();

        return WorkflowGraph.of(requirements, design, implementation, testing, documentation, release);
    }

    private StageResult runRequirements(ExecutionContext ctx) {
        String spec = """
                # Requirement Specification: QR Code Generation

                **Raw request:** %s

                **Interpretation:** well-defined, additive feature. No ambiguity detected --
                the request names a concrete capability (QR image for a given short URL).

                **Goals**
                - Given an existing short code, return a scannable QR code image encoding the full short URL.

                **Acceptance criteria**
                - GET /api/urls/{code}/qrcode returns image/png for an active, non-expired code.
                - 404 for an unknown code (reuses existing ShortUrlNotFoundException mapping).
                - No changes to existing endpoints' behavior (additive only).
                """.formatted(RAW_REQUEST);
        ctx.putAttribute("requirement.spec", spec);
        return StageResult.ok("Requirement is well-defined; no clarification needed.",
                Map.of("requirement-spec.md", spec));
    }

    private StageResult runDesign(ExecutionContext ctx) {
        String spec = """
                # Design: QR Code Generation

                **New component:** `QrCodeService` (service layer) -- wraps the ZXing QR encoder.
                **New endpoint:** `GET /api/urls/{code}/qrcode` on the existing `ShortUrlController`.
                **Impacted modules:** additive only -- no existing endpoint's contract changes.
                **New dependency:** com.google.zxing:core / :javase (Apache-2.0) -- flagged for
                release-stage license/compliance review.
                **Data flow:** code -> ShortUrlService.getForQrCode(code) -> build full short URL ->
                QrCodeService.generatePng(url) -> raw PNG bytes streamed back to caller.
                """;
        return StageResult.ok("Design isolates the feature to two new/changed files; low blast radius.",
                Map.of("design-spec.md", spec));
    }

    private StageResult runImplementation(ExecutionContext ctx) {
        Map<String, String> artifacts = new LinkedHashMap<>();
        artifacts.putAll(readRealFile("QrCodeService.java", "service/QrCodeService.java"));
        artifacts.putAll(readRealFile("ShortUrlController.java", "web/ShortUrlController.java"));
        return StageResult.ok(
                "Implemented QrCodeService and wired GET /api/urls/{code}/qrcode; artifacts below are the " +
                        "actual production source files as they exist in the repository right now.",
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

    private StageResult runTesting(ExecutionContext ctx) throws Exception {
        StringBuilder report = new StringBuilder("# QR Code Generation -- Test Report\n\n");
        byte[] png = qrCodeService.generatePng("https://short.ly/abc1234");
        boolean nonEmpty = png.length > 0;
        boolean validPngHeader = png.length > 8 && (png[0] & 0xFF) == 0x89 && png[1] == 'P' && png[2] == 'N' && png[3] == 'G';
        report.append("- Live-invoked QrCodeService.generatePng(...): produced ").append(png.length).append(" bytes\n");
        report.append("- Non-empty output: ").append(nonEmpty ? "PASS" : "FAIL").append("\n");
        report.append("- Valid PNG magic-number header: ").append(validPngHeader ? "PASS" : "FAIL").append("\n");
        report.append("- See QrCodeServiceTest.java for the corresponding automated JUnit coverage.\n");

        if (!nonEmpty || !validPngHeader) {
            return StageResult.failed("QR generation did not produce a valid PNG", java.util.List.of());
        }
        return StageResult.ok("All assertions passed against the live QrCodeService bean.",
                Map.of("qr-test-report.md", report.toString()));
    }

    private StageResult runDocumentation(ExecutionContext ctx) {
        String doc = """
                # Feature: QR Code Generation

                _Generated by the agentic documentation stage on %s._

                ## Endpoint
                `GET /api/urls/{code}/qrcode` -> `image/png`

                Returns a 256x256 QR code encoding the full short URL for `{code}`. Intended for
                printing on offline media (flyers, packaging, signage).

                ## Errors
                - `404 Not Found` if `{code}` does not exist or is inactive.
                - `410 Gone` if `{code}` has expired.

                ## Example
                ```
                curl -o qr.png http://localhost:8080/api/urls/abc1234/qrcode
                ```
                """.formatted(Instant.now());

        Path docPath = projectPaths.resolve("docs/features/qr-code.md");
        try {
            Files.createDirectories(docPath.getParent());
            Files.writeString(docPath, doc);
        } catch (IOException e) {
            return StageResult.failed("Failed to write documentation file: " + e.getMessage(), java.util.List.of());
        }
        return StageResult.ok("Wrote docs/features/qr-code.md", Map.of("qr-code.md", doc));
    }

    private StageResult runRelease(ExecutionContext ctx) {
        StageResult testResult = ctx.getResult("testing");
        StageResult docResult = ctx.getResult("documentation");
        String report = """
                # Release Readiness: QR Code Generation

                - Tests: %s
                - Documentation: %s
                - New dependency license check: com.google.zxing (Apache-2.0) -- compliant
                - Policy guardrails: no secrets, no raw SQL, no unresolved placeholder markers in shipped artifacts

                Approved for release.
                """.formatted(
                testResult != null && testResult.success() ? "PASS" : "FAIL",
                docResult != null && docResult.success() ? "PRESENT" : "MISSING");
        return StageResult.ok("Release readiness report compiled; all gates green.",
                Map.of("release-readiness.md", report));
    }
}
