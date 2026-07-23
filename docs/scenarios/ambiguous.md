# Scenario 3 — Ambiguous: "Make the analytics better"

`scenarioId: ambiguous-analytics-improvement`

This is the governance showcase: a single scenario that exercises ambiguity detection, human
interpretation-selection, dynamic re-planning, a policy-guardrail violation recovered via
fallback, and — deliberately — a permanent failure that triggers rollback and safe-stop. It is the
only one of the three scenarios that does **not** end in `COMPLETED`, and that is the point: a
governance layer that always reports success isn't actually enforcing anything.

## Raw request

> "Make the analytics better."

## 1. Requirement understanding: ambiguity detection

The Requirements stage runs a vague-language heuristic (`better|faster|improve|modern|robust|...`)
against the raw text. It matches, so instead of guessing, the stage enumerates three concrete
interpretations and pauses for a human decision — this **is** the entry/exit gate at work: a
`requiresHumanApproval` checkpoint whose reason field *is* the ambiguity report itself, so the
approver has everything needed to decide without any stage having run yet.

| Option | Scope | Risk |
|---|---|---|
| **A** (recommended) | Per-hour-of-day click distribution + week-over-week trend delta | Smallest safe increment, fits existing data model |
| B | Real-time streaming dashboard (WebSocket push) | Large scope, new infra |
| C | Geo/device breakdown via third-party IP-geolocation service | New external dependency, new compliance review (quasi-PII) |

The human approves with comment `"A"`; the engine stashes that decision into the shared
`ExecutionContext` so the Requirements executor (which only actually runs *after* approval) can
finalize a concrete spec around it.

## 2. Decomposition

```mermaid
flowchart LR
    R["requirements<br/>(human picks interpretation)"] --> D[design]
    D --> I["implementation<br/>(policy-gated, has fallback)"]
    I --> T["testing<br/>(no fallback — BLOCKING)"]
    I --> Doc[documentation]
    T --> Rel[release]
    Doc --> Rel
```

## 3. Dynamic re-planning

On its first pass, Implementation discovers that the hour-of-day aggregation needs a pre-aggregated
rollup table to meet the latency budget — information Design didn't have. Its `StageResult` sets
`triggersReplan=true, replanTargets={design}`. The engine marks `design` **and every transitive
dependent of it** (`implementation` itself, `testing`, `documentation`, `release`) `STALE` and
re-queues them — completed work is invalidated and redone with the new information, not silently
carried forward.

## 4. Policy violation → bounded retry → fallback

On the second pass, Implementation's naive first attempt at the rollup query uses raw string
concatenation — the same class of bug real coding agents actually make under time pressure. The
`PolicyGate` catches it on both retry attempts (`RetryPolicy(2, 150ms)`); when attempts are
exhausted, the configured **fallback executor** produces a parameterized-query version instead,
which passes the gate. This is recovery via fallback, not failure — the stage still ends
`SUCCEEDED`, just via its fallback path (`STAGE_FALLBACK_USED` in the audit trail).

## 5. Unrecoverable failure → rollback → safe-stop

Testing then fails a (deterministic, simulated) load test: the new rollup query exceeds its p95
SLA. **No fallback is configured for a performance regression** — that's an engineering judgment
call encoded directly in the graph: retrying or falling back to a different *text* doesn't fix a
query that is architecturally too slow; it needs real rework. With retries exhausted and
`Criticality.BLOCKING`, the engine:

1. Rolls back every `SUCCEEDED` stage with a rollback handler in reverse order — `documentation`,
   `implementation`, then `design` (all three, since Documentation happened to finish in the same
   parallel batch as Testing before the failure was known — see the concurrency note below).
2. Halts the run (`SAFE_STOP_TRIGGERED`, `RunStatus.HALTED`). `release` is never scheduled.

## 6. Actual captured audit trail

This is the real, unedited event sequence from a run of this scenario (`GET
/orchestrator/runs/{id}/audit`), included verbatim because it is the artifact that most directly
demonstrates the orchestration requirements:

```
 61 -               RUN_STARTED
 62 requirements    APPROVAL_REQUESTED        (ambiguity report, 3 interpretations)
 63 requirements    APPROVAL_GRANTED          approver: "A"
 64-67 requirements STAGE_* -> SUCCEEDED      (interpretation A finalized)
 68-71 design       STAGE_* -> SUCCEEDED      (initial: read-time aggregation)
 72-75 implementation STAGE_* -> SUCCEEDED    (discovery: rollup table needed)
 76  implementation REPLAN_TRIGGERED          invalidated: [design, implementation, testing, documentation, release]
 77-80 design       STAGE_* -> SUCCEEDED      (revised: includes rollup table)
 81-83 implementation STAGE_STARTED/EXIT_GATE attempt 1/2 -- policy violation (raw SQL concat)
 84  implementation POLICY_VIOLATION
 85  implementation STAGE_ATTEMPT_FAILED
 86  implementation STAGE_RETRY_SCHEDULED     backoff 150ms
 87-90 implementation attempt 2/2             -- same policy violation again
 91  implementation STAGE_FALLBACK_USED       compliant parameterized query
 92-98  testing/documentation run in parallel (interleaved log entries below)
 93-97 documentation STAGE_* -> SUCCEEDED     (drafted in parallel with testing)
 95,99-103 testing  attempt 1/2 FAILED, retry, attempt 2/2 FAILED -- SLA breach both times
104 testing         STAGE_FAILED_PERMANENTLY
105-106 documentation ROLLBACK_STARTED/COMPLETED
107-108 implementation ROLLBACK_STARTED/COMPLETED
109-110 design      ROLLBACK_STARTED/COMPLETED
111 testing         SAFE_STOP_TRIGGERED
112 -               RUN_HALTED
```

Note events 92–97: `testing` and `documentation` entry-gate/start events interleave with each
other, which is the parallel executor actually running both concurrently, not an artifact of
logging order.

**Concurrency nuance (documented, not a bug):** safe-stop halts *scheduling of new stages*
immediately; it does not force-kill stages already in flight in the same parallel batch, because
interrupting arbitrary in-progress work is its own risk. `documentation` happened to finish
successfully in the same batch as `testing`'s failure, so it was included in the rollback sweep —
correct behavior, since its (synthetic) artifact needs to be treated as un-shipped along with
everything else that depended on the now-reverted `design`/`implementation`.

## 7. Validation

- **Ambiguity is never silently resolved** — the pipeline cannot proceed past Requirements without
  an explicit human interpretation choice.
- **Re-planning is provable, not asserted** — `designRuns == 2` is a real, testable invariant (see
  `WorkflowEngineTest.replanInvalidatesAndReExecutesDependents` for the isolated unit-test version
  of this same mechanism).
- **Policy guardrails block non-compliant code even when the stage "succeeds"** — and recovery via
  fallback is visible and distinguished from a clean first-attempt success in both the audit trail
  and the metrics (`STAGE_FALLBACK_USED`).
- **A real failure does not get silently swallowed or retried forever** — bounded retries, then an
  honest `HALTED` outcome with full rollback, is the *correct* behavior here, not a bug to hide.

## 8. How to reproduce

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs \
  -H "Content-Type: application/json" \
  -d '{"scenarioId":"ambiguous-analytics-improvement"}'
# -> runStatus: AWAITING_APPROVAL, pendingApprovals: [requirements]

curl -s -X POST http://localhost:8080/orchestrator/runs/<runId>/approvals/requirements \
  -H "Content-Type: application/json" \
  -d '{"decision":"APPROVED","approver":"you","comment":"A"}'
# -> runStatus: HALTED, haltReason mentions 'testing'

curl -s http://localhost:8080/orchestrator/runs/<runId>/audit
curl -s http://localhost:8080/orchestrator/runs/<runId>/lineage
```
