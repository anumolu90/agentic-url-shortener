# Demo Script

A run-of-show for presenting this project live. Unlike [docs/scenarios/](scenarios/) (which are
engineering write-ups of *what happened*), this is a narrated script for *what to say and run, in
order*, with talking points and what the audience should notice at each step.

**Framing to repeat throughout:** the shortener is a realistic product; the orchestrator governing
its SDLC is the actual subject of the assignment. Every demo beat should land that distinction.

**Time budget:** ~15 min full walkthrough, ~5 min if only the ambiguous scenario is shown (see
[Shortcut version](#shortcut-version-5-minutes) at the end).

---

## Part 0 — Setup (before the audience is watching, if possible)

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # must be 21.x — see README's Mockito/ByteBuddy note
cd /Users/ram/projects/agentic-url-shortener
mvn spring-boot:run
```

Leave this running in a terminal pane. Have a second pane ready for `curl` commands. Optionally run
`mvn test` first and let the audience see "51 tests" scroll by as a confidence signal before the
live part starts.

**Say:** "This is a Spring Boot app serving two APIs on one port: the URL shortener product itself,
and a control plane for the orchestration engine that manages its SDLC. I'll show both, but the
orchestrator is the point — the shortener exists to give it something real to work on."

---

## Part 1 — The product (2–3 minutes, keep it brisk)

This part exists to establish the shortener is a real, non-trivial service, not a stub — so that
when the orchestrator later "reasons about the codebase," the audience believes there's a codebase
worth reasoning about.

```bash
# Create a short URL
curl -s -X POST http://localhost:8080/api/urls -H "Content-Type: application/json" \
  -d '{"longUrl":"https://example.com/some/page"}'
```

**Say:** "Standard create — dedupe, custom alias, and TTL are supported but I won't dwell on those."
Copy the returned `code` for the next commands.

```bash
curl -i http://localhost:8080/<code>                     # 302 redirect, records a click
curl -s http://localhost:8080/api/urls/<code>/analytics   # clicks by day, referrers
curl -s http://localhost:8080/api/urls/<code>/qrcode -o /tmp/qr.png && open /tmp/qr.png
```

**Say (while the QR PNG opens):** "That QR endpoint is actually one of the artifacts the
orchestrator itself produced — I'll come back to that in the greenfield scenario."

**One reliability beat, if time allows:** re-run the same `POST` with an `Idempotency-Key` header
twice to show replay returns the same code, then hit an expired/unknown code to show the 410-vs-404
split. Say: "that distinction is what the brownfield scenario fixes, live, later."

---

## Part 2 — The orchestrator (the main event)

**Say:** "Now the actual assignment. This is a dependency-graph engine — stages are nodes, edges are
depends-on. Each stage has entry/exit gates, can retry, fall back, roll back, and pause for human
approval. Three scenarios exercise different parts of that machinery on purpose, so no one scenario
is a kitchen-sink demo."

```bash
curl -s http://localhost:8080/orchestrator/scenarios
```

### Scenario A — Greenfield: "add QR codes" (clean, additive)

**Say:** "This is the well-specified, additive case — no ambiguity, so it goes straight to
execution. Watch for two things: testing and documentation running in *parallel* off the same
implementation output, and a human-approval gate before release because it ships a new public
endpoint."

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs \
  -H "Content-Type: application/json" -d '{"scenarioId":"greenfield-qr-code"}'
# note the run id
curl -s http://localhost:8080/orchestrator/runs/<id>
```

**Say (pointing at the response):** "It's paused — `AWAITING_APPROVAL` on `release`, with a reason
field explaining why: new public endpoint. This isn't a rubber stamp; a real approver reads that
reason before deciding."

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs/<id>/approvals/release \
  -H "Content-Type: application/json" \
  -d '{"decision":"APPROVED","approver":"you","comment":"lgtm"}'
curl -s http://localhost:8080/orchestrator/runs/<id>/audit
```

**Say:** "And that's the implementation artifact —" *(switch to editor, open
[QrCodeService.java](../src/main/java/com/schwab/agentic/shortener/service/QrCodeService.java))*
"— this is real production source, read live off disk and passed through the same policy gate every
other stage's output goes through. It's not a mock string standing in for code."

### Scenario B — Brownfield: fix the 410-vs-404 bug (real codebase scanning + retry)

**Say:** "This one starts from a bug report, not a feature request, and the design stage doesn't
fabricate an impact analysis — it actually greps the live source tree. Watch for two things: an
approval gate *before implementation* this time — because the fix touches the redirect hot path,
the highest-traffic endpoint — and a simulated transient test failure that recovers via retry."

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs \
  -H "Content-Type: application/json" -d '{"scenarioId":"brownfield-expiry-fix"}'
# -> AWAITING_APPROVAL, pendingApprovals: [implementation]

curl -s -X POST http://localhost:8080/orchestrator/runs/<id>/approvals/implementation \
  -H "Content-Type: application/json" \
  -d '{"decision":"APPROVED","approver":"you","comment":"reviewed"}'

curl -s http://localhost:8080/orchestrator/runs/<id>/metrics
```

**Say (on the metrics response):** "`testing: attempts=2, retries=1` — that's a real simulated
flake recovering with measured MTTR, not a scripted success. Contrast this approval gate with
greenfield's: there the risk was *shipping something new*, here it's *touching something everyone
already depends on* — the engine models those as different triggers."

### Scenario C — Ambiguous: "make the analytics better" (the closer)

**Say:** "This is the governance showcase, and the only one of the three that does *not* end in
`COMPLETED` — deliberately. A governance layer that always reports success isn't actually enforcing
anything. Watch for five things in one run: ambiguity detection, human interpretation choice,
dynamic re-planning, a policy violation recovered via fallback, and a real failure that triggers
rollback and safe-stop."

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs \
  -H "Content-Type: application/json" -d '{"scenarioId":"ambiguous-analytics-improvement"}'
# -> AWAITING_APPROVAL, pendingApprovals: [requirements]
```

**Say:** "It's already paused, before any stage has even run — the requirements stage matched a
vague-language heuristic against 'better' and refused to guess. It surfaced three concrete
interpretations with scope and risk instead." *(Optionally read out the three options — A: per-hour
click distribution, smallest safe increment; B: real-time streaming dashboard, large scope; C:
geo/device breakdown, new compliance review.)* "We'll approve option A."

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs/<id>/approvals/requirements \
  -H "Content-Type: application/json" \
  -d '{"decision":"APPROVED","approver":"you","comment":"A"}'
# -> after this call the run runs to completion on its own: HALTED
```

**Say (while it's mid-flight or right after):** "Under the hood, right now: implementation
discovered mid-run that it needs a rollup table design didn't know about, so it triggered a
re-plan — design and everything downstream got invalidated and redone with the new information.
Then its first attempt at the rollup query used raw string concatenation — a real SQL-injection-
shaped mistake — and the policy gate caught it twice before falling back to a parameterized version.
That's a recovered failure, the stage still succeeded. Then testing hit a load test the new query
can't pass, and *that* one has no fallback configured — a rollback-shaped fix is a judgment call
that the graph itself encodes: retrying different text doesn't fix an architecturally slow query."

```bash
curl -s http://localhost:8080/orchestrator/runs/<id>/audit
```

**Say (scrolling the audit trail):** "This is the full unedited sequence — ambiguity report,
approval, two design runs from the re-plan, two failed policy checks then a fallback, testing
failing twice, then rollback of documentation, implementation, and design in reverse order, then
`SAFE_STOP_TRIGGERED` and `RUN_HALTED`. Nothing here is swallowed or silently retried forever — it's
an honest failure with a full audit trail of why."

```bash
curl -s http://localhost:8080/orchestrator/runs/<id>/lineage
curl -s http://localhost:8080/orchestrator/metrics
```

**Say (closing):** "Lineage gives you what/why/inputs/outputs per stage — decision provenance, not
just pass/fail. And the aggregate metrics endpoint is counting retries, rollbacks, and MTTR across
every run this process has executed, which is what a reliability dashboard for this system would be
built on."

---

## Part 3 — Anticipated questions

- **"Are the stage agents calling a real LLM?"** No — deliberately deterministic Java executors
  behind a one-method `StageExecutor` interface, so the orchestration engine (the thing being
  evaluated) is fully verifiable and not at the mercy of non-deterministic model output. Swappable
  for a real Anthropic API call without touching the engine. See
  [ARCHITECTURE.md §4](ARCHITECTURE.md#4-key-design-decisions).
- **"Does it persist state across restarts?"** Run state is in-memory; the audit-trail JSONL file
  (`./data/audit-log.jsonl`) survives restarts, run status does not. Listed as a known limitation.
- **"Would the policy gate catch a determined bypass?"** Not currently — it's regex/substring-based,
  which is enough to demonstrate the guardrail mechanism (and genuinely catches the ambiguous
  scenario's SQL-concatenation case), but a production version would use a real static-analysis tool.
- **"Does rollback actually delete files?"** No — rollback handlers for real-file-producing stages
  are logged, not destructive, so a demo never risks losing real work. The rollback *mechanism* is
  still fully exercised end-to-end in the ambiguous scenario.

Full list: [README.md § Limitations and trade-offs](../README.md#limitations-and-trade-offs).

---

## Shortcut version (5 minutes)

If there's only time for one scenario, run **ambiguous-analytics-improvement** alone — it's the only
one that touches every governance mechanism (ambiguity, approval, re-plan, policy violation +
fallback, rollback, safe-stop) in a single run. Open with: "I'm going to show you the one scenario
that fails on purpose, because a governance layer that never fails isn't proving anything." Then
run Part 2 / Scenario C above start to finish, and close with the audit trail.
