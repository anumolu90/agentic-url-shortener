# Scenario 2 — Brownfield: distinguish expired vs missing short links

`scenarioId: brownfield-expiry-fix`

## Raw request

> "Bug report: GET /{code} returns 404 for both an unknown short code and an expired one.
> Monitoring can't distinguish 'never existed' from 'expired' traffic, which is masking how much
> of our 404 rate is actually expired-link churn."

## 1. Requirement understanding & decomposition

The Requirements stage normalizes this into a concrete, testable acceptance criterion: expired
codes must return `410 Gone`; unknown codes keep returning `404 Not Found`; no change to the
happy-path redirect behavior or latency.

```mermaid
flowchart LR
    R[requirements] --> D["design<br/>(real codebase scan)"]
    D --> I["implementation<br/>(human approval required)"]
    I --> T[testing]
    T --> Doc[documentation]
    Doc --> Rel[release]
```

Unlike the greenfield scenario, this DAG is fully sequential — the fix is small and every stage
needs the previous one's specific findings, so there's no independent branch to parallelize.

## 2. Codebase reasoning (the brownfield-specific requirement)

The Design stage does **not** fabricate an impact analysis — it runs
[`CodebaseScanner`](../../src/main/java/com/schwab/agentic/orchestrator/agents/CodebaseScanner.java)
against the live `src/main/java/.../shortener` tree, grepping for
`ShortUrlNotFoundException`, `ShortUrlExpiredException`, `isExpired`, and `resolve(`. The resulting
`impact-analysis.md` artifact lists the actual matching files and lines found in the repository at
run time — if someone renamed or removed one of those symbols, the report would change accordingly,
because it's reading the real source, not a static string.

This grounds the identified impact set: `RedirectController` (web), `ShortUrlService` (service),
`ShortUrlExpiredException` / `ShortUrlNotFoundException` (exception types), and
`GlobalExceptionHandler` (HTTP status mapping) — exactly the files the real fix touches.

## 3. Human approval checkpoint

`RedirectController.redirect(...)` is the highest-traffic endpoint in the service, so
**Implementation requires human approval** before it runs — a deliberately-placed high-impact-action
gate, distinct from the Release-stage approval in the greenfield scenario (there, the risk is
*shipping something new*; here, the risk is *touching something everyone already depends on*).

## 4. Orchestration trace (as executed)

```
RUN_STARTED
requirements   : SUCCEEDED
design         : SUCCEEDED (grounded in live codebase scan)
implementation : APPROVAL_REQUESTED ("highest-traffic endpoint...")
   run.status = AWAITING_APPROVAL
--- operator approves ---
implementation : APPROVAL_GRANTED -> executed -> exit gate (policy) ok -> SUCCEEDED
testing        : attempt 1/3 FAILED ("simulated transient H2 file-lock contention")
               : retry scheduled (backoff)
               : attempt 2/3 -> real ShortUrl.isExpired() assertions -> SUCCEEDED
documentation  : SUCCEEDED
release        : SUCCEEDED
RUN_COMPLETED
```

The one simulated transient failure and recovery on Testing is intentional: it's the vehicle for
demonstrating **bounded retry with backoff and MTTR measurement** without needing genuinely flaky
infrastructure. `GET /orchestrator/runs/{id}/metrics` reports `testing: attempts=2, retries=1,
succeeded=true, mttrMillis=<measured>` for this run.

The Implementation stage's artifacts are the real, current contents of
[`RedirectController.java`](../../src/main/java/com/schwab/agentic/shortener/web/RedirectController.java),
[`ShortUrlService.java`](../../src/main/java/com/schwab/agentic/shortener/service/ShortUrlService.java),
and
[`GlobalExceptionHandler.java`](../../src/main/java/com/schwab/agentic/shortener/web/GlobalExceptionHandler.java).
The Testing stage's live assertions exercise the real `ShortUrl.isExpired(...)` domain logic; the
authoritative HTTP-level coverage (410 vs 404, including a real elapsed-TTL wait) lives in
[`RedirectControllerIT`](../../src/test/java/com/schwab/agentic/shortener/web/RedirectControllerIT.java).

## 5. Validation

- **Policy guardrails**: implementation and release artifacts pass the same secret/SQL/TODO checks.
- **Human approval**: recorded before the shared redirect path was touched.
- **Retry + MTTR**: one simulated transient failure, recovered on retry, fully measured.
- **Regression safety**: acceptance criterion explicitly states "no change to happy-path behavior,"
  and `RedirectControllerIT` asserts the existing create→redirect→analytics flow still works
  alongside the new 410 behavior.

## 6. How to reproduce

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs \
  -H "Content-Type: application/json" \
  -d '{"scenarioId":"brownfield-expiry-fix"}'
# -> runStatus: AWAITING_APPROVAL, pendingApprovals: [implementation]

curl -s -X POST http://localhost:8080/orchestrator/runs/<runId>/approvals/implementation \
  -H "Content-Type: application/json" \
  -d '{"decision":"APPROVED","approver":"you","comment":"reviewed"}'
# -> runStatus: COMPLETED (after one retry on testing)

curl -s http://localhost:8080/orchestrator/runs/<runId>/metrics
```
