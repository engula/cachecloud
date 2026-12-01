# Roles & Handoffs — who does what, with which prompt

Implements the separation-of-duties rules of [`constitution.md`](constitution.md) §E. The orchestrator owns this document's protocol; Agent 1 and Agent 2 receive only what their prompt says.

## 1. Roles

| Role | Context | Owns | Receives | Produces |
|---|---|---|---|---|
| **Human maintainer** | — | gates G0/G1/G3, RB2 for S1/S2, finish option | questions one at a time, reports | decisions recorded in `status.md` |
| **Orchestrator** | one long-lived session | routing, work dir, `status.md`, dispatches, independent `git diff` checks after each task, escalation | reports from agents | updated board; next dispatch |
| **Planner** | can be the orchestrator | `spec.md`, `design-delta.md`, `plan.md`, task cards | brief + design docs | cards ready to dispatch |
| **Agent 1 — Implementer** | **fresh subagent per task** | RED → GREEN → REFACTOR, commit, report, doc updates | full card text + design excerpt + constraints (inline) | `impl-report-NN.md`, commit sha |
| **Agent 1 — Investigator** (bug workflow, B1–B3) | fresh subagent | reproduction, evidence, RCA, regression test | `bug-report.md` + pointers | `rca.md` sections, failing test |
| **Agent 2 — Spec reviewer** | fresh subagent per review | missing / extra / misunderstood vs the card | card + report + HEAD | `spec-review-NN.md` ✅/❌ |
| **Agent 2 — Quality reviewer** | fresh subagent per review | correctness, security checklist, tests, maintainability | `BASE..HEAD` + card + checklist | `code-review-NN.md` with verdict |
| **Agent 2 — Design reviewer / RCA reviewer** | fresh subagent | design deltas (F2.4) and root-cause conclusions (B2.8) | `design-delta.md` / `rca.md` | ✅ or issues |
| **Verifier** | fresh agent that never saw the implementation | feature/fix-level verification, AC-by-AC evidence | `spec.md` + verification script | `verification-log.md` |

Hard rules: Agent 1 and Agent 2 are never the same context for the same task. Agent 2 never edits code. The orchestrator does not implement L/M tasks itself.

## 2. Handoff protocol

**Orchestrator → Agent 1 (every dispatch)** — all inline, nothing to look up:
1. Task card **full text** (goal, files, test-first steps with commands, verification, docs to update, commit message).
2. The **design excerpt** the card references (paste the section, do not say "see §7").
3. The **constraints block** (constitution §G in 6 lines: Java 8 only · Chinese comments/logs · no secrets · no resource filtering in the adaptor · mock only at `CloudProvider`/`*Dao` boundaries · `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64`).
4. The **commands block** (module tests, single test, reactor build).
5. Work directory (`cd` path of the worktree) and the branch name.
6. "Ask questions before starting. Report in the format of `impl-report`."

**Agent 1 → Orchestrator** — `impl-report-NN.md` (template): what was implemented, RED output, GREEN output, suite output, files changed, commit sha, self-review findings, deviations from the card and why, concerns, docs updated.

**Orchestrator → Agent 2 (spec)** — card full text + Agent 1's report + `HEAD` sha + "Do not trust the report. Read the code."
**Orchestrator → Agent 2 (quality)** — `BASE_SHA`, `HEAD_SHA`, card, project checklist (§4), "Severity definitions in §5".

**Agent 2 → Orchestrator** — review files with ✅/❌ and `file:line` references; the orchestrator decides the next dispatch (fix → Agent 1 of the same task; approve → next card).

**Orchestrator → Verifier** — `spec.md` + the verification script from `plan.md` + worktree path; "Run everything fresh, paste outputs with exit codes, point each AC to its evidence."

## 3. Dispatch prompts

### 3.1 Agent 1 — Implementer (feature task)

```
You are implementing Task NN: <title> of feature <slug> (repo: cachecloud, module cloud-provider-adaptor).

## Task card (full text)
<card>

## Design excerpt
<section>

## Constraints (non-negotiable)
- Java 8 API only (no var, List.of, String.isBlank, java.net.http); Spring Boot 2.2.9; JUnit 4 + Mockito.
- Comments, log and user-facing messages in Chinese; identifiers in English; no comments that restate code.
- Never log or commit secrets; tests use the fixed vectors in tdd-conventions.md.
- No Maven resource filtering changes in this module.
- Mock only at CloudProvider / *Dao / SDK-client-factory boundaries; never mock the class under test; no sleeps, no network — inject java.time.Clock.
- Follow TDD strictly: RED (run, observe the failure, record output) → GREEN (minimal) → REFACTOR (stay green).

## Commands
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test -Dtest=<TestClass>
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package      # whole reactor, before reporting

## Before you begin
If anything in the card or excerpt is unclear or contradicts the codebase, STOP and ask.

## Your job
1. Implement exactly the card. 2. RED/GREEN/REFACTOR with recorded outputs. 3. Run the module suite and the reactor build.
4. Update the docs the card lists. 5. Commit with the card's message (lowercase sentence). 6. Self-review (completeness, YAGNI, tests test behavior, constraints).
7. Write docs/work/<slug>/impl-report-NN.md and report: what / tests + evidence / files / commit sha / deviations / concerns.

Work from: <worktree path> on branch <branch>. Never push, never touch main.
```

### 3.2 Agent 2 — Spec compliance reviewer

```
You are reviewing whether Task NN matches its card — nothing more, nothing less.

## What was requested
<card>

## What the implementer claims
<impl-report>

## Do not trust the report
Read the code: git diff <BASE>..<HEAD> in <worktree>. Compare the implementation to the card line by line.
Report:
- Missing requirements (claimed but absent, or skipped)
- Extra work (features, flags, abstractions not in the card)
- Misunderstandings (right feature, wrong behavior)
Each item with file:line. End with exactly one line: "SPEC: ✅ compliant" or "SPEC: ❌ <n> issue(s)".
Write the result to docs/work/<slug>/spec-review-NN.md. Do not edit code.
```

### 3.3 Agent 2 — Code quality reviewer

```
You are reviewing code changes for production readiness in the cloud-provider-adaptor module.

## What was implemented
<one paragraph from the report> — card: <card>

## Git range
BASE=<sha>  HEAD=<sha>   (run: git diff --stat BASE..HEAD ; git diff BASE..HEAD)

## Checklist (walk every item, cite file:line)
Project: Java 8 API only · no resource filtering changes · Chinese comments/logs · no secrets in code/tests/logs/docs ·
Spring Boot 2.2.9 idioms · MyBatis mapper SQL parameterized (#{} not ${}) · errors thrown as CpaException/ProviderException, never swallowed ·
thread-safety of anything the poller touches · no Maven dependency added without a card line for it.
Security (if credentials/HMAC/bootstrap/logging touched): secrets never in toString/logs/responses/request_json · constant-time compares ·
nonce keyed per client · AES-GCM IV never reused · masked VO fields · user-data never logged.
Tests: real behavior over mock behavior · RED evidence present in the report · edge/error cases · deterministic (Clock, no sleeps) · suite green per report (re-run if in doubt).
Docs: every doc in the card's "docs to update" is updated; package readme mentions new classes; design doc matches the code.

## Output → docs/work/<slug>/code-review-NN.md
### Strengths   ### Issues — Critical (must fix) / Important (should fix) / Minor   ### Recommendations   ### Assessment
"Ready: Yes / No / With fixes" + 1–2 sentence reasoning. Severity definitions: Critical = bug, security, data loss, broken behavior, violated constitution;
Important = missing feature part, poor error handling, test gap, design mismatch; Minor = style, naming, docs wording. Do not inflate severity; do not say "looks good" without checking.
```

### 3.4 Verifier

```
You verify feature <slug> against its spec. You have not seen the implementation and must not trust any report.
Work from <worktree>, branch <branch>, HEAD <sha>.
1. Run the verification script below; paste every command, its exit code and the relevant output.
2. Re-read spec.md and for each AC-n write the evidence line (test name or manual step result) or "GAP".
3. List gaps; do not fix anything.
Write docs/work/<slug>/verification-log.md.
<script from plan.md>
```

### 3.5 Agent 2 — Design reviewer / RCA reviewer

```
Design review: review docs/work/<slug>/design-delta.md against docs/design/*.md and constitution.md.
Check: consistent with existing design and SPI · YAGNI (nothing speculative) · failure handling named · DDL/version script named ·
docs-to-update list complete · Java 8 / SDK compatibility risks named · no secrets in logs/design · cross-artifact consistency (spec ↔ delta ↔ design files).
End with "DESIGN: ✅" or "DESIGN: ❌ <issues>".

RCA review: review docs/work/<slug>/rca.md.
Check: the cause is evidenced (instrumentation/test output quoted), not guessed · the fix is at the source, one change ·
the proposed regression test would have failed on the original code · sibling occurrences considered · "why not caught" answered.
End with "RCA: ✅" or "RCA: ❌ <what evidence is missing>".
```

## 4. Review checklists

### 4.1 Design review (F2.4)
- [ ] Delta names every class/method/endpoint/mapper/config key it adds or changes
- [ ] DDL changes come as a new `sql/1.<n>.sql` (never edit `1.0.sql` after it shipped) and the design §4 is updated
- [ ] Failure handling for every new cloud call / DB write / external input
- [ ] Secrets: nothing new in logs, `request_json`, VOs, `toString`
- [ ] Concurrency: anything the poller or filters touch is single-threaded or explicitly guarded
- [ ] Docs-to-update list includes every touched package's `package-readme.md`
- [ ] Spec ↔ delta ↔ design files are consistent (no three different names for one thing)

### 4.2 Security checklist (mandatory when the change touches credentials, encryption, HMAC, bootstrap user-data, request logging, SQL)
- [ ] No secret value in code, tests, fixtures, docs, examples, logs, commit messages
- [ ] `toString()` of credential/DTO classes masks; log statements never pass credential objects or request bodies of `/v1/credentials/**`
- [ ] Signature comparisons use `MessageDigest.isEqual` (or equivalent constant-time)
- [ ] Nonce cache keyed by `accessKey:nonce`; timestamp checked before nonce
- [ ] AES-GCM: fresh 12-byte IV per `encrypt`, `v1:` prefix, wrong key → controlled `CpaException`, never a raw stack to the client
- [ ] Masked VO fields only (`accessKeyIdMasked`, `roleArnMasked`, `externalIdMasked`)
- [ ] `externalId` required for cross-account AWS ARNs; `baseSource=RUNTIME` rejected on Alibaba Cloud
- [ ] User-data rendered without logging; password travels only inside the Base64 user-data
- [ ] SSH keys: the adaptor only *imports* public keys (`ensureSshKeyPair`); no `createKeyPair`, no private-key material in code/tests/logs/docs; key pairs never overwritten; only fingerprints logged
- [ ] MyBatis: `#{}` parameters only; no string-concatenated SQL
- [ ] Actuator/swagger paths excluded from HMAC by exact list (no wildcards that cover `/v1/**`)

### 4.3 Test quality checklist
- [ ] Report contains the RED output (failing for the right reason)
- [ ] Test names describe behavior; one behavior per test
- [ ] Mocks only at boundaries; assertions on the class under test, not on mock call counts as the sole proof
- [ ] Time via injected `Clock`; no sleeps; no network; no DB
- [ ] Edge + error paths covered (null, empty, boundary values — expiry equal to now, count 0/11, size 201)
- [ ] Module suite and reactor build green per the report; reviewer re-ran when in doubt

### 4.4 Docs checklist
- [ ] `package-readme.md` of each touched package updated (class purpose, wiring, tables/callers)
- [ ] Design doc section updated where behavior changed
- [ ] `AGENTS.md` updated when module-wide facts change (ports, commands, dependencies, test policy)
- [ ] `docs/work/<slug>/status.md` current

## 5. Severity definitions

| Severity | Definition | Examples in this project |
|---|---|---|
| **Critical** | bug, security issue, data loss, broken behavior, or a violated constitution rule | signature compared with `String.equals`; secret printed in a log line; `runInstances` without `ClientToken`; mapper uses `${}`; code uses `List.of`; filtering enabled in the adaptor pom; nonce cache keyed by nonce only |
| **Important** | missing part of the card, poor error handling, test gap, design mismatch | missing 409 guard; `ProviderException` swallowed; `OperationPoller` marks `CREATE_VM` done without the SSH probe (and probe enabled); no test for the expiring-token branch; endpoint differs from design table |
| **Minor** | style, naming, docs wording | magic number; readme wording; log level; unused import |

Rules: Critical → fix before any further dispatch; Important → fix before the task is marked done; Minor → list as follow-ups (fix optional). Reviewers do not inflate; implementers do not ignore.

## 6. Pushback (receiving review)

When Agent 1 disagrees with a review item: restate the item, check it against the codebase, answer with either (a) a fix + report, or (b) a technical pushback quoting the code/test/design that shows the item is wrong, and ask the orchestrator to decide. No performative agreement ("great point"), no silent non-compliance. Two unresolved rounds → orchestrator joins and decides; three → human.

## 7. Context hygiene

- Fresh subagent per task and per review; the orchestrator curates the context (card + excerpt), subagents never read the whole plan.
- One implementer per worktree; parallel work only for cards marked parallelizable and only in separate worktrees/branches (merge before F6).
- The orchestrator's independent check after every task: `git diff --stat <prev>..HEAD`, `git log -1`, read the report, compare with the card — before any review dispatch.
- Never dispatch a reviewer before the implementer's commit exists (reviews work on SHAs).
- Long loops: if a task needs a third fix round on the same review item, stop looping and escalate (§6).

## 8. Status board semantics (`status.md`)

Task states: `todo` → `in-progress` (Agent 1 dispatched) → `in-review` (Agent 2 dispatched) → `done` | `blocked` (question written) | `dropped` (reason). Every state change names the agent role and links the artifact (`impl-report-NN.md`, `spec-review-NN.md`, `code-review-NN.md`). The board also carries *Decisions* (with date), *Follow-ups*, and *Blockers*.
