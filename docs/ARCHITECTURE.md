# Architecture Overview

This repository contains two things, deliberately kept separate:

1. **The product**: a URL shortener service (`com.schwab.agentic.shortener`) — core APIs,
   analytics, and reliability features. This is the system under change.
2. **The orchestrator**: an agentic SDLC orchestration engine (`com.schwab.agentic.orchestrator`)
   that plans, executes, governs, and audits the work of building/changing the product above.
   This is the actual subject of the assignment — the "critical differentiator."

The two are connected: the orchestrator's scenarios read and write real files in the shortener
source tree, and its policy guardrails run real static-analysis checks against them. It is not a
simulation running next to the codebase; it operates on the codebase.

## 1. Component map

```mermaid
flowchart TB
    subgraph Product["Shortener product (com.schwab.agentic.shortener)"]
        API["REST API<br/>ShortUrlController / RedirectController"]
        SVC["ShortUrlService<br/>(dedupe, expiry, idempotency)"]
        RL["RateLimiterService<br/>(token bucket)"]
        Cache["shortUrlLookup cache"]
        DB[("H2 (file-mode)<br/>short_url / click_event / idempotency_record")]
        QR["QrCodeService (zxing)"]
        API --> SVC
        API --> RL
        SVC --> Cache
        SVC --> DB
        API --> QR
    end

    subgraph Orchestrator["Orchestrator (com.schwab.agentic.orchestrator)"]
        Ctrl["OrchestratorController<br/>(trigger / approve / inspect)"]
        Catalog["ScenarioCatalog<br/>(greenfield / brownfield / ambiguous)"]
        Engine["WorkflowEngine<br/>(the orchestration core)"]
        Graph["WorkflowGraph + StageNode<br/>(DAG, gates, retry/fallback/rollback config)"]
        Policy["PolicyEngine / PolicyGate<br/>(security, compliance, change-control)"]
        Audit["AuditLogger<br/>(in-memory + JSONL file)"]
        Metrics["MetricsCollector<br/>(success rate, retries, rollbacks, MTTR, latency)"]
        Registry["RunRegistry<br/>(in-memory run state)"]
        Ctrl --> Catalog
        Ctrl --> Engine
        Ctrl --> Registry
        Engine --> Graph
        Engine --> Policy
        Engine --> Audit
        Engine --> Metrics
        Catalog --> Scan["CodebaseScanner<br/>(real static analysis)"]
    end

    Scan -.reads.-> Product
    Catalog -."implementation artifacts = real files".-> Product
```

## 2. Orchestration model

### 2.1 Explicit dependency graph with entry/exit gates

Every scenario builds a `WorkflowGraph` of six `StageNode`s: **requirements → design →
implementation → {testing, documentation} → release**. Each node declares:

- `dependsOn(...)` — its upstream stages (the DAG edges).
- an **entry gate** (precondition, checked once before the first attempt) and an **exit gate**
  (postcondition, checked against the stage's output after every attempt). Exit gates are where
  policy guardrails (`PolicyGate`) are wired in — a stage can return `success=true` and still be
  rejected if its artifact violates a guardrail.
- a `RetryPolicy` (bounded attempts + backoff), an optional `fallback` executor, an optional
  `rollbackHandler`, and a `Criticality` (`BLOCKING` vs `DEGRADED`) that decides how the engine
  reacts to a *permanent* failure of that stage.
- whether it `requiresHumanApproval(reason)` — a hard checkpoint the engine will not schedule past
  without an external decision.

`WorkflowGraph` validates that every dependency reference resolves to a real node and that the
graph is acyclic (topological check) at construction time, so a malformed scenario fails at
startup, not mid-run.

### 2.2 Execution loop: sequential + parallel with synchronization

`WorkflowEngine.advance(run)` repeatedly computes the set of *ready* nodes (status `PENDING`/
`STALE` whose dependencies are all `SUCCEEDED`) and submits all of them concurrently to a shared
thread pool via `CompletableFuture`, joining before recomputing readiness. Two independent
branches (e.g. `testing` and `documentation`, both depending only on `implementation`) therefore
execute **in real parallel threads**, and their common downstream dependency (`release`) is a
genuine synchronization point — it only becomes ready once both futures have completed. This is
verified directly in `WorkflowEngineTest.independentBranchesRunInParallelAndSyncAtJoin`, which
asserts an actual concurrent high-water-mark of 2, not just sequential-looking output.

### 2.3 Cross-stage context and decision lineage

`ExecutionContext` is the run's shared blackboard: a map of arbitrary attributes, a map of each
stage's `StageResult` (artifacts + notes), and an **append-only decision lineage** — a
`List<Decision>` recording, for every stage completion, re-plan, and permanent failure, what
happened, why, and what it consumed/produced. Later stages can read earlier stages' attributes and
results; a human (or an auditor) can reconstruct *why* the pipeline ended up where it did purely
from the lineage, without needing the raw logs.

### 2.4 Human approval checkpoints

A node with `requiresHumanApproval(reason)` becomes `AWAITING_APPROVAL` the first time it's ready,
and the engine returns control to the caller (`advance()` is synchronous but non-blocking on
human input — it simply stops scheduling that branch). `WorkflowEngine.submitApproval(...)`
resolves the pending `ApprovalRequest`, stashes the decision/approver/comment into the shared
context (so stage executors can react to *what* was approved, not just *that* it was), and calls
`advance()` again to resume. A `REJECTED` decision is treated as a permanent stage failure and
flows through the same criticality-based handling as any other failure (see below).

### 2.5 Bounded retry, fallback, rollback, safe-stop

- **Retry**: each stage attempt runs up to `RetryPolicy.maxAttempts()`, with exponential backoff
  between attempts. Every attempt, failure, and backoff is audited.
- **Fallback**: if all attempts are exhausted, a configured fallback executor gets one more try
  (e.g. the ambiguous scenario's Implementation stage falls back from a raw-SQL-concatenation
  attempt rejected by policy to a parameterized-query version).
- **Rollback**: if a stage with `Criticality.BLOCKING` fails permanently (retries + fallback both
  exhausted, or rejected on approval), the engine walks already-`SUCCEEDED` upstream stages in
  reverse order and invokes each one's `rollbackHandler`, marking them `ROLLED_BACK`.
- **Safe-stop**: after rollback, the run transitions to `HALTED` and scheduling stops entirely —
  no further stage is started. `HALTED` is a distinct terminal state from `FAILED` (see §2.6).

A `Criticality.DEGRADED` failure takes a different path: the failing stage is marked `FAILED`,
its transitive dependents are marked `SKIPPED` (not stuck `PENDING`), but **independent sibling
branches are allowed to finish** — a partial, explainable outcome (`RunStatus.FAILED`) rather than
an all-or-nothing halt.

### 2.6 Dynamic re-planning

A `StageResult` can set `triggersReplan=true` with a set of `replanTargets`. When the engine sees
this on a successful stage, it marks every target *and its transitive dependents* `STALE` (and, if
any of them requires human approval, clears their prior approval so they ask again). `STALE` nodes
are treated exactly like `PENDING` by the readiness check, so they get re-queued and re-executed
with the updated context — this is how the ambiguous scenario's Implementation stage, upon
discovering it needs a schema change mid-flight, forces Design (and everything downstream of it)
to be redone rather than silently proceeding on stale assumptions.

### 2.7 Policy guardrails

`PolicyEngine` runs a fixed rule set (no hardcoded secrets, no raw SQL string concatenation, no
unresolved TODO/FIXME markers) against every stage's artifacts. `PolicyGate` wraps this as an exit
gate, so a stage that "succeeds" but produces non-compliant output is still rejected and enters the
normal retry/fallback/rollback path — governance is enforced by the graph, not opt-in per stage.

### 2.8 Observability: audit trail and reliability metrics

Every governance-relevant event (gate checks, retries, approvals, policy violations, re-plans,
rollbacks, safe-stops, run start/end) is written to `AuditLogger` — kept in memory for the REST
API and mirrored to an append-only `./data/audit-log.jsonl` file for durability. `MetricsCollector`
tracks, per stage and aggregated across all runs: attempt/retry counts, rollback occurrences,
**MTTR** (time between a stage's first failure and its eventual recovery via retry/fallback), and
**end-to-end run latency**, from which `success rate`, `avg retries/run`, and `avg rollbacks/run`
are derived. All of this is exposed read-only via `GET /orchestrator/runs/{id}/audit`,
`/lineage`, `/metrics`, and the aggregate `GET /orchestrator/metrics`.

## 3. Run lifecycle (control flow)

```mermaid
sequenceDiagram
    participant Op as Operator (curl/UI)
    participant Ctrl as OrchestratorController
    participant Eng as WorkflowEngine
    participant Ctx as ExecutionContext
    participant Aud as AuditLogger/Metrics

    Op->>Ctrl: POST /orchestrator/runs {scenarioId}
    Ctrl->>Eng: start(runId, graph, ctx)
    loop advance()
        Eng->>Eng: compute ready nodes
        par parallel stage execution
            Eng->>Ctx: execute stage, apply gates/retry/fallback
            Eng->>Aud: log gate checks, attempts, outcome
        end
        alt stage requires approval
            Eng-->>Ctrl: run.status = AWAITING_APPROVAL
        else all stages resolved
            Eng-->>Ctrl: run.status = COMPLETED / FAILED / HALTED
        end
    end
    Ctrl-->>Op: RunStatusResponse
    Op->>Ctrl: POST /runs/{id}/approvals/{stage} {decision}
    Ctrl->>Eng: submitApproval(...)
    Eng->>Eng: advance() resumes
    Ctrl-->>Op: updated RunStatusResponse
    Op->>Ctrl: GET /runs/{id}/audit | /lineage | /metrics
```

## 4. Key design decisions

| Decision | Rationale |
|---|---|
| Stage "agents" are deterministic Java executors, not live LLM calls | Keeps the orchestration engine (the actual subject of this exercise) fully real, deterministic, and testable without API keys/network/cost. `StageExecutor` is a one-method functional interface — swapping in a real Anthropic API call per stage is a drop-in change that touches zero engine code. |
| `advance()` is synchronous and pause/resume via re-invocation, not a background actor/state machine framework | Simpler to reason about and test than a fully async saga; parallelism still happens for real within one `advance()` call via a shared thread pool, which is what the assignment's "parallel paths with synchronization" actually requires. |
| Greenfield/Brownfield scenarios read and write **real** files in the shortener source tree | Demonstrates genuine codebase reasoning and genuine output generation rather than illustrative text. The QR-code feature and the expiry-vs-missing fix are real, shipped, tested code — not mock artifacts. |
| Ambiguous scenario's artifacts are synthetic/illustrative, not real file edits | Part of what that scenario demonstrates is a *rejected* implementation (raw SQL concatenation). It must be structurally impossible for a deliberately-bad example to land in the real codebase, even inside a demo. |
| Audit trail is JSONL-on-disk + in-memory, not a database | Sufficient for "audit-grade observability" in a prototype without adding a persistence dependency; each line is a self-contained, greppable JSON event. |
| Run state (`RunRegistry`) is in-memory only | Acceptable for a single-process prototype; a production version would persist `WorkflowRun`/`ExecutionContext` so runs survive a restart (see Limitations in the README). |
| Rollback handlers for real-file-producing stages are logged, not destructive | Actually deleting/reverting files mid-demo is a good way to lose real work. The rollback *mechanism* is fully exercised (see the ambiguous scenario); it's deliberately non-destructive for stages that touch the real repository. |
