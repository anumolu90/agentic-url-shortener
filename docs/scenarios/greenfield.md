# Scenario 1 — Greenfield: QR code generation

`scenarioId: greenfield-qr-code`

## Raw request

> "Add the ability to generate a QR code for any short URL, so it can be printed on offline media
> (flyers, packaging) and scanned back to the destination link."

## 1. Requirement understanding & decomposition

This request is well-defined and additive — no ambiguity heuristic fires. The Requirements stage
records that explicitly (contrast with the [ambiguous scenario](ambiguous.md), where it does), and
produces concrete acceptance criteria: a new `GET /api/urls/{code}/qrcode` endpoint returning
`image/png`, reusing the existing 404 mapping, with no change to any existing endpoint's contract.

Task decomposition into the six-stage DAG:

```mermaid
flowchart LR
    R[requirements] --> D[design]
    D --> I[implementation]
    I --> T[testing]
    I --> Doc[documentation]
    T --> Rel[release]
    Doc --> Rel
    Rel -.human approval.-> Rel
```

`testing` and `documentation` both depend only on `implementation`, so they run **in parallel**;
`release` synchronizes on both and additionally requires human sign-off (new public endpoint).

## 2. Codebase reasoning

Design stage output: new component `QrCodeService` (wraps ZXing), one new endpoint on the existing
`ShortUrlController`, one new dependency (`com.google.zxing`, Apache-2.0). Impacted surface is
additive-only — no existing file's *behavior* changes, which is why this stage does not require
approval (contrast with [brownfield](brownfield.md), where touching the redirect hot path does).

## 3. Orchestration trace (as executed)

```
RUN_STARTED
requirements   : entry gate ok -> executed -> exit gate ok -> SUCCEEDED
design         : entry gate ok -> executed -> exit gate ok -> SUCCEEDED
implementation : entry gate ok -> executed -> exit gate (policy) ok -> SUCCEEDED
   [parallel]  testing        : entry gate ok -> executed -> exit gate ok -> SUCCEEDED
   [parallel]  documentation  : entry gate ok -> executed -> exit gate ok -> SUCCEEDED
release        : APPROVAL_REQUESTED ("ships a new public endpoint...")
   run.status = AWAITING_APPROVAL
--- operator approves ---
release        : APPROVAL_GRANTED -> executed -> exit gate (policy) ok -> SUCCEEDED
RUN_COMPLETED
```

The Implementation stage's artifacts are **the actual production source files** —
[`QrCodeService.java`](../../src/main/java/com/schwab/agentic/shortener/service/QrCodeService.java)
and the QR endpoint in
[`ShortUrlController.java`](../../src/main/java/com/schwab/agentic/shortener/web/ShortUrlController.java)
— read live off disk and passed through the same `PolicyGate` every other stage's output goes
through. The Testing stage genuinely invokes `QrCodeService.generatePng(...)` on the running bean
and asserts a valid PNG header, in addition to the JUnit coverage in
[`QrCodeServiceTest`](../../src/test/java/com/schwab/agentic/shortener/service/QrCodeServiceTest.java).
The Documentation stage writes a real file to `docs/features/qr-code.md`.

## 4. Validation

- **Policy guardrails** (`PolicyGate`) ran against the real implementation and release artifacts:
  no secrets, no raw SQL concatenation, no unresolved TODO/FIXME markers.
- **Human approval checkpoint** on Release: shipping a new public endpoint requires explicit
  sign-off, and the approval reason names the specific things to check (tests green, docs present,
  new dependency's license).
- **Metrics for a clean run**: 0 retries, 0 rollbacks, `RunStatus.COMPLETED`. This is the baseline
  against which the brownfield and ambiguous runs' retry/rollback numbers are meaningful.

## 5. How to reproduce

```bash
curl -s -X POST http://localhost:8080/orchestrator/runs \
  -H "Content-Type: application/json" \
  -d '{"scenarioId":"greenfield-qr-code"}'
# -> runStatus: AWAITING_APPROVAL, pendingApprovals: [release]

curl -s -X POST http://localhost:8080/orchestrator/runs/<runId>/approvals/release \
  -H "Content-Type: application/json" \
  -d '{"decision":"APPROVED","approver":"you","comment":"looks good"}'
# -> runStatus: COMPLETED

curl -s http://localhost:8080/orchestrator/runs/<runId>/metrics
curl -s http://localhost:8080/orchestrator/runs/<runId>/audit
```
