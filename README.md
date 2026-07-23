# Agentic URL Shortener

A URL shortener service built and governed by an **agentic SDLC orchestration layer** — the
assignment's actual subject. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full design
and [docs/ENGINEERING_SUMMARY.md](docs/ENGINEERING_SUMMARY.md) for the final plan/rationale/risk
write-up.

## What's here

- **The product** (`com.schwab.agentic.shortener`): short-link creation with dedupe/custom
  alias/TTL, redirect with click analytics, QR code generation, and reliability features
  (idempotency keys, per-IP rate limiting, a read-through cache, and a 410-vs-404 distinction for
  expired vs unknown links).
- **The orchestrator** (`com.schwab.agentic.orchestrator`): a dependency-graph-based engine that
  runs the product's SDLC — requirements → design → implementation → testing/documentation →
  release — with entry/exit gates, bounded retry/fallback/rollback/safe-stop, human-approval
  checkpoints, policy guardrails, dynamic re-planning, and an audit trail + reliability metrics.
- **Three demonstration scenarios** (`docs/scenarios/`): [greenfield](docs/scenarios/greenfield.md)
  (add QR codes), [brownfield](docs/scenarios/brownfield.md) (fix a real bug via real codebase
  scanning), and [ambiguous](docs/scenarios/ambiguous.md) (a vague request that exercises every
  governance mechanism, including a deliberate, fully-recovered failure).

## Interpreting the assignment

The brief asks for a URL shortener *and* an orchestration layer that manages that shortener's SDLC.
Two ambiguities were resolved explicitly, rather than guessed silently:

1. **What does "agent" mean here?** The brief doesn't specify whether stage agents must call a
   real LLM. I built the orchestration engine (graph, gates, governance, observability) to be
   fully real and tested, with stage logic as deterministic Java executors behind a one-method
   `StageExecutor` interface — swappable for real Anthropic API calls without touching the engine.
   This keeps the actual differentiator (orchestration) verifiable and reviewable instead of
   depending on non-deterministic model output. See [ARCHITECTURE.md §4](docs/ARCHITECTURE.md#4-key-design-decisions).
2. **How "from scratch" should the shortener be?** I built genuine core APIs, analytics, and
   reliability features (not a stub), sized to plausibly support three real SDLC scenarios rather
   than a maximal feature set.

## Setup

**Prerequisites:** JDK 21, Maven 3.9+.

> ⚠️ If you have multiple JDKs installed (common with Homebrew on macOS, e.g. both `openjdk` and
> `openjdk@21`), make sure `JAVA_HOME` points at a **21.x** JDK before building. This project hit
> a real Mockito/ByteBuddy incompatibility with a Java 26 JDK during development — the fix was
> pinning `JAVA_HOME`, not changing the code. Example:
> `export JAVA_HOME=$(/usr/libexec/java_home -v 21)`

```bash
# Build + run all tests (51 tests: unit + Spring Boot integration)
mvn test

# Run the app (serves both the shortener API and the orchestrator control plane on :8080)
mvn spring-boot:run
```

The app uses a file-backed H2 database at `./data/shortener` (created on first run) and writes the
orchestrator's audit trail to `./data/audit-log.jsonl`. Delete `./data/` to reset all state.

## Shortener API

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/urls` | Create a short URL. Body: `{longUrl, customAlias?, ttlSeconds?}`. Supports `Idempotency-Key` header. |
| `GET` | `/{code}` | Redirect (302) to the long URL; records a click. Returns `410` if expired, `404` if unknown. |
| `GET` | `/api/urls/{code}` | Look up a short URL's metadata. |
| `GET` | `/api/urls/{code}/analytics` | Total clicks, clicks-by-day, top referrers. |
| `GET` | `/api/urls/{code}/qrcode` | PNG QR code encoding the short URL. |
| `DELETE` | `/api/urls/{code}` | Deactivate a short URL. |

```bash
curl -X POST http://localhost:8080/api/urls -H "Content-Type: application/json" \
  -d '{"longUrl":"https://example.com/some/page"}'
curl -i http://localhost:8080/<code>
curl http://localhost:8080/api/urls/<code>/analytics
```

## Orchestrator control plane

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/orchestrator/scenarios` | List available scenarios. |
| `POST` | `/orchestrator/runs` | Trigger a run. Body: `{scenarioId}`. |
| `GET` | `/orchestrator/runs/{id}` | Current stage-by-stage status + pending approvals. |
| `POST` | `/orchestrator/runs/{id}/approvals/{stageId}` | Resolve a checkpoint. Body: `{decision: APPROVED\|REJECTED, approver, comment?}`. |
| `GET` | `/orchestrator/runs/{id}/audit` | Full structured audit trail for the run. |
| `GET` | `/orchestrator/runs/{id}/lineage` | Decision lineage (what/why/inputs/outputs per stage). |
| `GET` | `/orchestrator/runs/{id}/metrics` | Per-stage attempts/retries/rollbacks/MTTR for the run. |
| `GET` | `/orchestrator/metrics` | Aggregate reliability metrics across all runs this process has executed. |

Full walkthroughs with real, captured output for all three scenarios (including the exact audit
trail of the ambiguous scenario's re-plan/policy-violation/rollback sequence) are in
[docs/scenarios/](docs/scenarios/).

## Testing approach

- **Unit tests** (`*Test.java`): pure-logic coverage with no Spring context —
  `ShortUrl.isExpired`, `Base62CodeGenerator`, `QrCodeService`, `ShortUrlService` (Mockito-mocked
  repositories), and — the most important suite — `WorkflowEngineTest`, which builds small
  synthetic graphs to independently verify sequencing, real parallel execution with
  synchronization, approval pause/resume, retry-then-succeed, fallback, blocking-rollback-halt,
  degraded-skip-but-siblings-continue, policy-gate rejection, and re-planning, plus
  `WorkflowGraphTest` (cycle/unknown-dependency detection), `PolicyEngineTest`, and
  `MetricsCollectorTest`.
- **Integration tests** (`*IT.java`, run by `mvn test` via a broadened Surefire include pattern):
  `RedirectControllerIT` drives the real HTTP layer end-to-end (create → redirect → analytics →
  QR code, plus 410-vs-404 and idempotency replay) against an in-memory H2 database.
  `OrchestratorScenariosIT` drives all three scenarios through the real REST control plane and
  asserts their documented outcomes (including the ambiguous scenario's rollback/safe-stop path).
- Run everything: `mvn test` (51 tests).

## Limitations and trade-offs

- **Stage "agents" are deterministic, not live LLM calls.** This was a deliberate choice (see
  above) to keep the orchestration engine itself verifiable; it means the *content* of a stage's
  reasoning is fixed per scenario rather than adaptive. The `StageExecutor` interface is the
  intended extension point.
- **Run state is in-memory** (`RunRegistry`, `MetricsCollector`). A restart loses in-flight run
  status (though the audit-trail JSONL file on disk survives). Production would persist
  `WorkflowRun`/`ExecutionContext`.
- **Policy rules are regex/substring-based, not AST-based.** Good enough to demonstrate the
  guardrail *mechanism* (and to genuinely catch the SQL-concatenation example), but a determined
  bypass (e.g. string-building via concatenation split across variables) wouldn't be caught. A
  production version would use a real static-analysis tool (Semgrep, SpotBugs, a language AST).
- **Rollback handlers for real-file-producing stages are non-destructive (logged only).** Actually
  reverting/deleting files during a demo risks losing real work; the rollback *mechanism* is fully
  exercised end-to-end in the ambiguous scenario, whose artifacts are synthetic by design.
- **Single-process, no auth on the orchestrator control plane.** Fine for a local prototype;
  production would need authn/authz on approval endpoints specifically, since those are the
  highest-impact actions in the system.
- **H2 file-mode database, in-process rate limiter and cache.** Appropriate for a prototype;
  horizontal scaling would need a shared datastore (Postgres), a distributed cache, and a
  distributed rate limiter (e.g. Redis token buckets) — none of which change the service's API.
- **No pagination on the analytics endpoint.** Acceptable at prototype data volumes; would need
  cursor-based pagination on `click_event` before real production traffic.
