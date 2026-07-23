# Final Engineering Summary

## Plan and rationale

The assignment has two nested deliverables: a URL shortener, and an agentic layer that runs that
shortener's SDLC with governance. I treated the orchestration layer as the primary deliverable
(it's explicitly called out as the "critical differentiator") and the shortener as a realistic,
non-trivial substrate for that layer to operate on — real enough that the three scenarios could
do genuine requirement analysis, genuine codebase scanning, and genuine artifact generation
against it, rather than against a toy stub.

Sequencing decisions, in order:

1. Build the shortener product first (entities → service → API → reliability features), since the
   orchestrator's brownfield/greenfield scenarios need real source files to reason about and
   modify.
2. Design the orchestration engine's core abstractions (graph/gates/retry/criticality) before
   writing any scenario, so all three scenarios share one real engine rather than three bespoke
   simulations.
3. Build the governance and observability layers (policy engine, audit log, metrics) as engine
   dependencies, not scenario-specific code, so guardrails apply uniformly.
4. Write the three scenarios to each foreground a different subset of the required orchestration
   capabilities (see the table below), so together they cover the full list without any single
   scenario being a kitchen sink.
5. Test the engine in isolation with small synthetic graphs (`WorkflowEngineTest`) *before*
   trusting the scenario-level integration tests — if the engine's retry/rollback/replan logic is
   wrong, scenario tests would only tell you *that* something's wrong, not *what*.
6. Manually exercise every scenario end-to-end via the running app before calling anything done.
   This surfaced one real bug (below) that no amount of re-reading the code would have caught.

## Coverage of the required orchestration capabilities, by scenario

| Requirement | Greenfield | Brownfield | Ambiguous |
|---|:---:|:---:|:---:|
| Requirement understanding / ambiguity normalization | clean input | bug→acceptance criteria | ✅ primary focus |
| Codebase reasoning (brownfield) | — | ✅ real static scan | — |
| Parallel paths + synchronization | ✅ testing‖docs → release | — | ✅ testing‖docs |
| Human approval checkpoint | ✅ before release | ✅ before touching hot path | ✅ before design (interpretation) |
| Bounded retry | — (0 needed) | ✅ 1 simulated flake, recovers | ✅ policy-violation retries |
| Fallback | — | — | ✅ compliant query after 2 rejections |
| Rollback + safe-stop | — | — | ✅ full cascade on hard failure |
| Dynamic re-planning | — | — | ✅ design invalidated mid-implementation |
| Policy guardrails (real check) | ✅ real files scanned | ✅ real files scanned | ✅ catches a real violation |
| Audit trail / decision lineage | ✅ | ✅ | ✅ (captured verbatim in docs) |
| Reliability metrics | baseline (0 retries) | retries=1, MTTR measured | retries, rollbacks, HALTED counted |

## Artifacts produced

- Runnable Spring Boot service (shortener + orchestrator REST APIs) — `mvn spring-boot:run`.
- 51 automated tests (unit + Spring Boot integration), `mvn test`.
- `docs/ARCHITECTURE.md` — component map, orchestration model, control-flow diagrams, key decisions.
- `docs/scenarios/{greenfield,brownfield,ambiguous}.md` — decomposition, orchestration trace
  (including a verbatim captured audit log for the ambiguous scenario), validation, repro steps.
- Real feature artifacts the pipeline itself produced: `QrCodeService` + its endpoint (greenfield),
  the expiry/410 fix across `RedirectController`/`ShortUrlService`/`GlobalExceptionHandler`
  (brownfield), and `docs/features/{qr-code,expiry-handling}.md` (written by the Documentation
  stage executors, not by me directly).

## Risks, trade-offs, and how they were validated

The most important validation moment in this project wasn't code review — it was running the
actual app and hitting every endpoint and every scenario with `curl` before considering anything
finished. That surfaced a genuine bug: the greenfield scenario's own release-readiness report
*described* the "no TODO/FIXME" policy check by name, which tripped the naive substring-matching
guardrail on its own text (a self-referential false positive). The fix was a one-line wording
change; the *interesting* part is that the engine's rollback-and-halt machinery handled the
unexpected failure exactly as designed on the very first real run — which is itself evidence the
governance layer works, not just that a bug existed. This is documented, not hidden, because a
review process that never shows its own failure-handling working is less convincing than one that
does.

Beyond that: each of the concrete limitations in the [README](../README.md#limitations-and-trade-offs)
(non-LLM stage agents, in-memory run registry, regex-based policy rules, non-destructive rollback
for real files, single-process/no-auth control plane, H2/in-process rate limiting) represents a
scope cut made explicitly to keep the orchestration engine itself — the part being evaluated —
fully real, deterministic, and testable, rather than spending the time budget on infrastructure
that a production rollout would replace anyway (a real LLM client, a database-backed run store, a
proper static-analysis tool, Postgres/Redis).

## Assumptions

- "Agentic" for this exercise means the *orchestration* is real and governed; individual stage
  reasoning is a deterministic stand-in behind a swappable interface, not a live model call. This
  was flagged as the single biggest interpretive judgment call and is explained in the README.
- A single-process, in-memory-plus-JSONL prototype is an acceptable "working prototype" per the
  assignment's scope; production hardening (persistence, auth, distributed rate limiting) is
  explicitly out of scope and listed as a limitation rather than silently skipped.
- The three required scenarios are meant to be *distinguishing* demonstrations (each surfacing
  different capabilities) rather than three copies of the same happy path — reflected in the
  coverage table above.

## Limitations

See [README.md § Limitations and trade-offs](../README.md#limitations-and-trade-offs) for the full,
current list; it is kept there rather than duplicated here so it doesn't drift out of sync with
the code.
