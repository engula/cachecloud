# Feature Workflow — multi-stage, task-listed, Agent 1 implements / Agent 2 reviews

Use this for anything that adds or changes behavior (new endpoint, new provider method, new config, DDL change, new `cachecloud-web` task). For bugs use [`bugfix-workflow.md`](bugfix-workflow.md). Rules that apply everywhere: [`constitution.md`](constitution.md).

```mermaid
flowchart LR
  F0[F0 Intake & route] --> F1[F1 Specify] --> F2[F2 Design] --> F3[F3 Plan] --> F4[F4 Implement per task] --> F5[F5 Review per task] --> F6[F6 Verify] --> F7[F7 Finish]
  F4 -. task fails .-> F4
  F5 -. issues .-> F4
  F6 -. gaps .-> F3
```

Per task, F4 and F5 form the inner loop:

```mermaid
sequenceDiagram
  autonumber
  participant O as Orchestrator
  participant A1 as Agent 1 (Implementer, fresh)
  participant A2s as Agent 2 (Spec reviewer, fresh)
  participant A2q as Agent 2 (Quality reviewer, fresh)
  O->>A1: task card + design excerpt + constraints (full text, inline)
  A1-->>O: questions? (answered before work starts)
  A1->>A1: RED: write failing test, run, record output
  A1->>A1: GREEN: minimal code, run, suite green
  A1->>A1: REFACTOR, self-review, commit, impl-report
  A1-->>O: implementation report
  O->>O: git diff --stat / git log (independent check)
  O->>A2s: card + report + HEAD SHA → "read the code, not the report"
  A2s-->>O: spec-review ✅ / ❌ with file:line
  loop while ❌
    O->>A1: fix gaps/extras (same task)
    A1-->>O: fixed + report
    O->>A2s: re-review
  end
  O->>A2q: BASE_SHA..HEAD_SHA + card + project checklist
  A2q-->>O: code-review (Critical / Important / Minor / verdict)
  loop while Critical or Important
    O->>A1: fix (or push back with evidence)
    A1-->>O: fixed + report
    O->>A2q: re-review delta
  end
  O->>O: status.md → done for task NN; next card
```

---

## F0 — Intake & route

**Owner:** Orchestrator. **Input:** the request (or a plan phase). **Output:** `docs/work/<slug>/feature-brief.md` + `status.md`, branch + worktree.

| ID | Task | Done when |
|---|---|---|
| F0.1 | Classify: feature / bug / chore / refactor / question. Bugs → `bugfix-workflow.md`. | recorded in `status.md` header |
| F0.2 | Size it: **S** (one task, pure logic, no API/DDL/`cachecloud-web`), **M** (part of one plan phase, API or mapper change), **L** (cross-phase, DDL, new provider, `cachecloud-web` integration). Mark **security-relevant** if it touches credentials, encryption, HMAC, bootstrap user-data, request logging or SQL. | size + risk flags in brief |
| F0.3 | Pick autonomy level (README §4): security-relevant or L → ≤ L1; S + non-security → L2 allowed. | level in brief |
| F0.4 | Create the work dir from templates: `feature-brief.md`, `status.md` (task board with the stage checklist). | files exist |
| F0.5 | Branch + worktree: `git worktree add .worktrees/<slug> -b feat/<slug> <base-branch>` (`<base-branch>` = `main`, or the active integration branch such as `feat/cloud-provider-vm-hosts` before it merges to `main`; `.worktrees/` is git-ignored). Never work directly on `main`. | `git worktree list` shows it |
| F0.6 | If this executes a plan phase: copy the phase text and the referenced design sections into the brief (pre-approved spec); note which plan tasks are in scope. | brief lists plan task ids |
| F0.7 | Fast lane? S-size → write the brief as ≤ 10 lines including one acceptance scenario and go to F3 (skip F1/F2). | decided |

**Gate G0** — human confirms scope, size and autonomy (L1/L2 rule otherwise). **Blocked** questions go to `status.md`.

## F1 — Specify (what & why, no technology)

**Owner:** Planner. **Input:** brief, design docs, plan. **Output:** `spec.md`.

| ID | Task | Done when |
|---|---|---|
| F1.1 | User stories and **functional requirements** as numbered EARS sentences: `FR-3: WHEN a request carries a nonce that was seen within the window THE SYSTEM SHALL respond 401 UNAUTHORIZED with message "nonce reused".` | every story has ≥ 1 FR |
| F1.2 | **Non-functional requirements**: performance targets, security constraints (constitution §G), compatibility (Java 8, SDK versions). | NFR list |
| F1.3 | **Out of scope** list (explicit, so reviewers can flag scope creep). | list |
| F1.4 | **Acceptance scenarios** `AC-n` in Given/When/Then, each mapped to FR ids — these become the tests and the verification checklist. | every FR covered by ≥ 1 AC |
| F1.5 | **Clarify**: mark every ambiguity `[NEEDS CLARIFICATION]`, ask the human **one question at a time**, record answers under *Decisions* with date. | zero open markers |
| F1.6 | Map to design docs: list affected sections of the adaptor/integration design and the plan; flag anything the design does not cover → becomes F2 work. | section list |

**Gate G1** — every FR has an AC; no open clarification; approval line `Approved: <who> <date>` (L1) or orchestrator decision recorded (L2).

## F2 — Design (how)

**Owner:** Planner, reviewed by Agent 2 (design review). **Output:** `design-delta.md` + **updated design docs**.

| ID | Task | Done when |
|---|---|---|
| F2.1 | Write `design-delta.md`: classes/methods (signatures), endpoints (table rows), DDL (new `sql/1.<n>.sql` for anything after `1.0.sql`), config keys, mapper statements, state-machine changes. | a reviewer can implement from it without guessing |
| F2.2 | Risk & security notes: secrets handling, Java 8 API, SDK compatibility, dependency-tree impact, thread-safety (poller), resource filtering, logging content. | notes present |
| F2.3 | **Apply the delta to the design docs** (`docs/design/*.md`) — the design files must already describe the feature before code exists. | design file edited in the same branch |
| F2.4 | Design review (Agent 2, checklist `roles-and-handoffs.md` §4.1): consistency with constitution and existing design, YAGNI, failure handling, docs list. Fix until ✅. | `design-review` note ✅ in `status.md` |

**Gate G2** — design review ✅; design docs updated. For "matches design §x.y exactly" the delta may be three lines — still written.

## F3 — Plan (task cards)

**Owner:** Planner. **Output:** `plan.md` + `task-card-NN.md` + `verification-log.md` skeleton.

| ID | Task | Done when |
|---|---|---|
| F3.1 | `plan.md`: ordered tasks with `depends-on`, marks for parallelizable tasks (independent files only), and the feature-level verification script (exact commands + expected results + manual curl/SQL steps for DB/API parts). | every AC appears in at least one card or in the verification script |
| F3.2 | One **task card** per task (`templates.md`): goal, files, **test-first steps with exact commands and the expected failure message**, GREEN, REFACTOR, verification commands, docs to update, commit message, constraints excerpt. Size ≤ 2 h of agent work — split otherwise. | cards written |
| F3.3 | Order cards so that each one leaves the module suite green and the reactor build green (no card ends in a broken build). | order checked |
| F3.4 | Human approval of the plan (L1). | approval line |

**Gate G3** — cards are test-first, small, dependency-ordered; approval recorded.

## F4 — Implement (per task; Agent 1)

**Owner:** Agent 1 — a **fresh subagent per task**. Orchestrator dispatches with the card's **full text inline** plus the design excerpt (never "read the plan file"), the constitution's §G constraints, and the commands reference.

| ID | Task (Agent 1 unless noted) | Done when |
|---|---|---|
| F4.1 | Read card + excerpt; **ask questions before starting** if anything is unclear (orchestrator answers, then work proceeds). | no open questions |
| F4.2 | **RED**: write the failing test(s) from the card; run the card's RED command; confirm it fails *for the expected reason* (not a typo/compile error); paste the output into `impl-report-NN.md`. | failing output recorded |
| F4.3 | **GREEN**: minimal code to pass; run the test → pass; run the whole module suite → green. Record both outputs. | recorded |
| F4.4 | **REFACTOR**: keep green; no new behavior; names; remove duplication. | suite still green |
| F4.5 | Self-review (completeness vs card, YAGNI, tests test behavior, constraints §G: Java 8, Chinese comments, no secrets, no filtering). Fix findings now. | checklist in report |
| F4.6 | Update the docs listed in the card (`package-readme.md`, design section, `AGENTS.md`). | diff shows doc changes |
| F4.7 | Commit (lowercase sentence), write `impl-report-NN.md` (what / tests / evidence / files / deviations / concerns), report back to the orchestrator. | commit sha in report |
| F4.8 | Orchestrator: `git diff --stat <prev-sha>..HEAD`, read the report, compare with the card; if the task failed or drifted → dispatch a **fix subagent** with specific instructions (do not fix by hand in L/M features). | independent check done |

**Gate G4 (per task)** — RED observed & recorded, GREEN recorded, module suite green, docs updated, commit + report exist.

## F5 — Review (per task; Agent 2)

**Owner:** Agent 2 — **fresh subagent per review**, two dispatches in this order. Agent 2 never edits code.

| ID | Task | Done when |
|---|---|---|
| F5.1 | **Spec compliance review** (dispatch prompt `roles-and-handoffs.md` §3.2): "do not trust the report — read the code"; report missing / extra / misunderstood items with `file:line`. | `spec-review-NN.md` ✅ or ❌ |
| F5.2 | On ❌: Agent 1 (same task) fixes → re-review; loop until ✅. No quality review before this is ✅. | ✅ |
| F5.3 | **Code quality review** (prompt §3.3): `BASE_SHA..HEAD_SHA`, project checklist (§4), severity Critical / Important / Minor, verdict. | `code-review-NN.md` |
| F5.4 | On Critical/Important: Agent 1 fixes (or pushes back with evidence — `receiving-code-review` rules) → re-review the delta; loop until none open. Minor → recorded as follow-ups. | no open Critical/Important |
| F5.5 | **Docs check**: every doc in the card's "docs to update" is actually updated; package readme reflects the new classes; design doc matches the code. Missing → back to Agent 1. | ✅ |
| F5.6 | Orchestrator updates `status.md` (task → done, links to reports), then dispatches the next card. | board current |

**Gate G5 (per task)** — spec ✅ **and** quality ✅, no open Critical/Important, docs updated.

## F6 — Verify (feature level)

**Owner:** Verifier — a fresh agent that never saw the implementation. **Output:** `verification-log.md`.

| ID | Task | Done when |
|---|---|---|
| F6.1 | Run the feature-level verification script from `plan.md` on the final tree: module tests, full reactor build (`mvn -B package`, JDK 11 locally), `dependency:tree` diff if the pom changed, manual curl/SQL steps — against the **docker local loop** (integration design §12.1: real containers, real SSH) when the feature touches VM/operation/bootstrap/integration code, against the in-memory mock for API-shape-only features. | outputs pasted with exit codes |
| F6.2 | Re-read `spec.md` AC by AC; for each, point to the test or the manual evidence that proves it. | every AC evidenced |
| F6.3 | Gaps → new task cards (back to F3/F4). Missing evidence is a gap even if the code "looks right". | none open |
| F6.4 | Retrospective notes (≤ 5 lines): what slowed the agents down, what should move into the constitution/conventions/templates. | notes in log |

**Gate G6** — every acceptance scenario evidenced in `verification-log.md`.

## F7 — Finish

**Owner:** Orchestrator with the human.

| ID | Task | Done when |
|---|---|---|
| F7.1 | Final whole-branch review by a fresh Agent 2 (`git diff main...HEAD`): cross-task consistency, leftover debug code, secrets scan (`grep -rn "AKIA\|LTAI\|secret" -i` on the diff), Java 8 API scan. | review ✅ |
| F7.2 | Docs sync: design docs, plan status line, `AGENTS.md` (module facts), readmes, `pr.md` from template. | done |
| F7.3 | Verify tests one last time, then present the four options: merge locally / push + PR / keep branch / discard (typed confirmation for discard). Execute the choice; remove the worktree for options 1 and 4. | option executed |
| F7.4 | Close `status.md` (all tasks done/dropped, follow-ups listed). | board closed |

---

## Fast lane (S-size, non-security)

F0 (brief ≤ 10 lines with one AC) → F3 (1–2 cards) → F4 → F5 as **one combined review dispatch** (spec + quality in one `code-review` using both checklists) → F6 = the card's verification → F7. Security-relevant tasks are never fast-laned.

## Executing an implementation-plan phase with this workflow

The plan's phases are pre-approved scope; the design docs are the pre-approved design. **Ordering follows `docs/plans/2026-12-01-milestones.md`** (local dev model first: the Docker-backed local loop — M0 → M3 — is built before any cloud provider; the milestone doc lists every task with its design references and verification, and each task is one feature run). Per phase:

1. **F0**: create the work dir; copy the phase's file list and verification into the brief; `size = L` for phases 6–10, `M` otherwise; `security-relevant` for phases 1 (hmac, cipher), 3 (credentials), 6/7 (bootstrap, client factories).
2. **F1** becomes a check: list the plan phase's requirements as FR/AC (mostly copy-paste from the plan's *Verify* lines); ask only what the plan leaves open (plan §16 open questions).
3. **F2** is "matches design §…"; write the delta only where the phase needs detail the design lacks.
4. **F3**: derive task cards — one card per cohesive unit; suggested breakdown:

| Plan phase | Suggested features (slugs) | Cards (hint) |
|---|---|---|
| 0 Scaffold | `adaptor-scaffold` | pom + root module entry; app class + yml + `StartupValidator` (RED: validator rejects a short key); logback; `sql/1.0.sql` applied locally; health check |
| 1 Foundation | `common-envelope`, `credential-cipher`, `hmac-auth`, `swagger-config` | `ApiResponse`/`ErrorCode`/handler (MockMvc RED: unknown exception → 500 envelope); `AesGcmCredentialCipher` (round trip, wrong key); `SecretFingerprint`; `HmacSigner` (fixed vectors); `NonceCache` (replay); `CachedBodyRequestWrapper`; `HmacAuthFilter` (401 cases, bypass list); `cpa-curl.sh` |
| 2 SPI & mock | `provider-spi-models`, `credential-client-registry`, `mock-provider` | models/enums; registry (unknown code → 400); client registry (cache key, evict closes); mock provider state machine |
| 2b Docker provider (local dev) | `docker-dev-vm-image`, `docker-engine-cli`, `docker-ip-allocator`, `docker-provider`, `docker-local-endpoints` | `Dockerfile`/`entrypoint.sh` build (manual evidence: `docker run` + ssh login); `DockerCliEngine` JSON parsing with recorded fixtures; `IpAllocator` (lowest free, exhausted); `DockerBootstrap` env per ssh mode + argument-vector safety; `DockerCloudProvider` with `FakeDockerEngine` (run/stop/start/restart/rm/inspect, labels, static IP); `StartupValidator` refuses non-local profiles; `/v1/local/status` + `/reset`. Feature-level verification = the end-to-end loop in integration design §12.1 (real containers, real SSH) |
| 3 Credentials & metadata | `credential-crud`, `credential-verify-audit`, `assume-role-template`, `metadata-endpoints`, `instance-catalog` | validation matrix (parameterized RED); masking; fingerprint duplicate; verify-on-create persists nothing on failure; expiry guard; audit rows; template rendering; TTL cache; catalog: zone availability filter, eligibility flags/reasons, stable ordering, `PriceTable` (unknown → null) |
| 8 VM | `vm-service-create`, `vm-lifecycle-actions`, `vm-sync-hostpool`, `vm-controller`, `instance-type-rules` (ported from cloud-redis-manager), `network-guard` | guards (PostPaid, subnet∈vpc, expiring credential, REGISTERED delete); sync rules; MockMvc per endpoint; `InstanceSpecSelector` (ported matrix), `LaunchRequestValidator` (all problems at once), `ZonePlanner`; `NetworkGuard` (off/warn/strict, `VPC_MISMATCH`, `createVpc` refused), `InstanceMetadataDetector` (recorded metadata fixtures, declared-vs-detected), startup refusal without a home network |
| 4 Network | `network-vpc`, `network-subnet` | sync upsert rules; `managed=0` delete → 409; create/delete via `OperationService` |
| 5 Operations (+ long polling) | `operation-service`, `operation-poller`, `operation-long-poll` | `submit` guard → 409; `REBOOT_VM` not polled; poller: create needs SSH probe, timeout, delete-gone, expired credential, grouping one call per group; `OperationWaitRegistry`: completion wakes waiters, register-then-recheck race, timeout → 200 RUNNING, `waitFor=all`, `waitSeconds` > max → 400 (MockMvc async) |
| 6 Alibaba Cloud | `cloud-init-userdata`, `aliyun-client-factory`, `aliyun-metadata`, `aliyun-network`, `aliyun-vm` | user-data modes; factory auth types; status mapper (parameterized); API wrappers with mocked SDK clients; real-account smoke test logged manually |
| 7 AWS | `aws-client-factory`, `aws-metadata`, `aws-network`, `aws-vm` | provider types per auth type; `pending` ambiguity; `NetworkInterfaces` branch when `assignPublicIp`; smoke test incl. cross-account assume role |
| 9 Hardening | `provider-error-mapping`, `readmes-agents-md` | throttling → skip tick; 422 payload; readmes + `AGENTS.md` |
| 10 `cachecloud-web` integration | `cloud-adaptor-client`, `cloud-vm-service`, `cloud-vm-provision-task`, `cloud-vm-release-task`, `cloud-vm-controller` | see `tdd-conventions.md` §9 for the testing decision; each card carries a curl + SQL verification script; the feature-level verification runs the **docker local loop** (integration design §12.1): long-poll `waitOperation`, real `checkSsh`, `machine_info` mapping, Redis install from `cpa-dev-repo`, release guards |

5. **F4–F7** as above.

## Stop rules (any stage)

- A card cannot be made test-first → the design is wrong or too coupled; back to F2.
- Agent 1 needs > 3 fix rounds on one review item → orchestrator joins the review to resolve the disagreement; do not keep looping.
- Verification cannot be scripted → the AC is not a requirement yet; back to F1.
