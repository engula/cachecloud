# AI-Agent TDD Workflow — `cloud-provider-adaptor`

TDD workflows for AI agents working on the `cloud-provider-adaptor` sub-project (and the phase-10 integration code inside `cachecloud-web`). Every feature and every bug fix moves through **named stages**, each stage is a **list of tasks**, each task is **implemented by Agent 1 (Implementer)**, **reviewed by Agent 2 (Reviewer)**, and every stage leaves a **document artifact** behind — doc-driven end to end.

| | |
|---|---|
| Version | 0.1 (draft) |
| Date | 2026-12-01 |
| Applies to | `cloud-provider-adaptor/` (new module) and the `cachecloud-web` integration pieces of [plan phase 10](../plans/2026-12-01-cloud-provider-adaptor-plan.md); executed in the order of the [milestone plan](../plans/2026-12-01-milestones.md) (local dev model first) |
| Source of truth | [Constitution](constitution.md) → [Adaptor design](../design/2026-12-01-cloud-provider-adaptor-detailed-design.md) / [Integration design](../design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md) → [Implementation plan](../plans/2026-12-01-cloud-provider-adaptor-plan.md) → task cards → code |
| Tooling | Agent-agnostic (opencode / Claude Code / Codex). Skills from `obra/superpowers` are referenced where installed; the stages work without them. |

## 1. Documents in this set

| Document | Read it when | Length |
|---|---|---|
| [`constitution.md`](constitution.md) | **Always, first.** The always-true rules every agent must follow (spec-kit style). | 1 page |
| [`feature-workflow.md`](feature-workflow.md) | You are about to implement a feature (stage list, task lists, gates, artifacts, fast lane, feature breakdown of the plan). | ~4 pages |
| [`bugfix-workflow.md`](bugfix-workflow.md) | You are about to fix a bug (triage routing, reproduce → root cause → regression test → fix → review → close, hotfix path). | ~3 pages |
| [`roles-and-handoffs.md`](roles-and-handoffs.md) | You dispatch or act as Agent 1 / Agent 2 / Verifier (dispatch prompts, handoff protocol, severity definitions, pushback rules). | ~3 pages |
| [`tdd-conventions.md`](tdd-conventions.md) | You write a test or run one (tooling, commands, naming, mocking boundaries, fixed vectors, test catalog per package, evidence format). | ~4 pages |
| [`templates.md`](templates.md) | You create any artifact (brief, design delta, task card, reports, reviews, bug report, RCA, verification log, status board, PR). | ~5 pages |
| [`examples.md`](examples.md) | You want to see a complete feature task and a complete bug fix done the right way. | ~5 pages |

## 2. The two workflows at a glance

```mermaid
flowchart LR
  subgraph F["Feature workflow (feature-workflow.md)"]
    direction LR
    F0[F0 Intake & route] --> F1[F1 Specify] --> F2[F2 Design] --> F3[F3 Plan task cards] --> F4[F4 Implement · TDD per task] --> F5[F5 Review · 2-stage per task] --> F6[F6 Verify feature] --> F7[F7 Finish]
  end
  subgraph B["Bug-fix workflow (bugfix-workflow.md)"]
    direction LR
    B0[B0 Triage & route] --> B1[B1 Reproduce] --> B2[B2 Root cause] --> B3[B3 Regression test RED] --> B4[B4 Fix GREEN] --> B5[B5 Review] --> B6[B6 Verify & close]
  end
```

| Stage | Who | Artifact produced | Gate to pass |
|---|---|---|---|
| F0 Intake & route | Orchestrator | `docs/work/<slug>/feature-brief.md` (draft), branch/worktree | human (or autonomous rule) agrees on scope + size |
| F1 Specify | Planner | `spec.md` (requirements + acceptance scenarios) | G1: every requirement has a scenario; no open clarifications |
| F2 Design | Planner → Reviewer | `design-delta.md` + updated design docs | G2: design review checklist ✅ |
| F3 Plan | Planner | `plan.md` + `task-card-NN.md` | G3: cards are test-first, ≤ 2 h, deps explicit |
| F4 Implement | **Agent 1** per task | code + tests + commit + `impl-report-NN.md` | G4 (per task): RED observed, GREEN, suite green |
| F5 Review | **Agent 2** per task | `spec-review-NN.md`, `code-review-NN.md` | G5 (per task): spec ✅ **then** quality ✅, docs updated |
| F6 Verify | Verifier (fresh agent) | `verification-log.md` | G6: every acceptance scenario evidenced |
| F7 Finish | Orchestrator + human | final review, PR/merge | tests green on final tree; human picks option |
| B0 Triage | Orchestrator | `bug-report.md`, branch | severity + route decided |
| B1 Reproduce | Agent 1 (Investigator) | reproduction steps + evidence in `rca.md` | reproduced deterministically |
| B2 Root cause | Agent 1 → Agent 2 | `rca.md` (hypothesis + evidence) | RB2: reviewer confirms the cause is evidenced, fix is at the source |
| B3 Regression test (RED) | Agent 1 | failing test + recorded output | fails for the right reason |
| B4 Fix (GREEN) | Agent 1 | minimal fix, suite green, revert-check | regression test passes; fails again when fix reverted |
| B5 Review | Agent 2 | `spec-review`, `code-review` | scope = RCA only; defense-in-depth considered |
| B6 Verify & close | Verifier / Orchestrator | `verification-log.md`, sibling-pattern scan | evidence recorded; follow-ups filed |

## 3. Roles (summary — details in `roles-and-handoffs.md`)

| Role | Who | Does | Never does |
|---|---|---|---|
| Human maintainer | you | approves scope/spec/plan, answers `[NEEDS CLARIFICATION]`, chooses the finish option | — |
| Orchestrator | main agent session | routes, creates work dir + status board, dispatches agents, updates `status.md` after every task | implements L/M tasks itself (context pollution); skips a gate |
| Planner | agent (can be the orchestrator) | writes `spec.md`, `design-delta.md`, `plan.md`, task cards | writes production code |
| **Agent 1 — Implementer** | fresh subagent per task | RED → GREEN → REFACTOR, commits, self-reviews, writes `impl-report-NN.md` | reviews its own work as the reviewer; widens scope; "while I'm here" changes |
| **Agent 2 — Reviewer** | fresh subagent per review (two dispatches: spec, then quality) | reads code (not the report), finds gaps/extras, checks project security & style rules, gives a verdict | implements fixes; approves with open Critical/Important issues |
| Verifier | fresh agent that never saw the implementation | runs the feature-level verification script, re-reads scenarios, records evidence | trusts reports |
| Investigator | Agent 1 in the bug-fix workflow until B3 | reproduces, instruments, traces to the source, writes the RCA | proposes fixes before Phase-1 investigation is complete |

## 4. Autonomy levels

| Level | Who approves F0/F1/F3 gates | Who executes F4–F6 | Who picks F7 | Use for |
|---|---|---|---|---|
| L0 supervised | human | agents, human watches each task | human | new areas, security-sensitive (credentials, HMAC, bootstrap) |
| L1 gated (default) | human approves spec + plan once | agents run all tasks + reviews autonomously, stop on blockers | human | most features |
| L2 autonomous | orchestrator (only for S-size, non-security) | agents | orchestrator merges to the **feature branch only**, opens PR, never touches `main` | small, low-risk, well-specified tasks |

Regardless of level: Agent 1 ≠ Agent 2 for the same task, spec review precedes quality review, and nothing is reported "done" without fresh command evidence.

## 5. Work directory — the doc trail

Every feature/bug gets a folder, committed with the branch (small text files only):

```
docs/work/<slug>/
├── status.md              task board (orchestrator-owned; always current)
├── feature-brief.md       or bug-report.md
├── spec.md                F1
├── design-delta.md        F2 (may be "none — matches design §x.y")
├── plan.md                F3 (task list + dependencies)
├── task-card-01.md …      F3, one per task
├── impl-report-01.md …    F4, one per task (includes RED/GREEN evidence)
├── spec-review-01.md …    F5
├── code-review-01.md …    F5
├── verification-log.md    F6 / B6
├── rca.md                 bug-fix workflow (B1–B2)
└── pr.md                  F7 (PR description)
```
Templates: [`templates.md`](templates.md). Slug examples: `credential-crud`, `hmac-auth-filter`, `aliyun-provider`, `fix-nonce-cache-key`.

Branch names: `feat/<slug>` / `fix/<slug>`; commits are short lowercase sentences (repo convention), one logical step per commit (`test: …` is **not** the convention — write "add hmac signer tests", "implement hmac signer").

## 6. Starting points (what to say to the orchestrator)

| You want | Say | Orchestrator does |
|---|---|---|
| A new feature | "Implement feature: <one line>. Autonomy L1." | F0 → creates `docs/work/<slug>/`, asks the F1 questions one at a time, proceeds through gates |
| Execute plan phase N | "Run plan phase 3 (Credentials) with the feature workflow." | F0 uses the plan + design as pre-approved spec; F1 becomes a check; F3 derives task cards from the phase |
| A bug | "Fix bug: <symptom>. Seen on <env>." | B0 → severity/route → B1 … |
| A quick typo/config | "Chore: <one line>." | fast lane of the feature workflow (single task, single combined review) |

## 7. What was borrowed from where

| Source | Borrowed |
|---|---|
| `obra/superpowers` (skills installed in this environment) | brainstorm → plan → execute chain; TDD "iron law" and RED→GREEN→REFACTOR with *observed* failures; fresh subagent per task; **two-stage review (spec compliance, then code quality)**; "do not trust the report — read the code"; systematic debugging's four phases and the "3 failed fixes = architecture problem" stop rule; "evidence before claims"; final review + four finish options; worktree isolation |
| `github/spec-kit` | **constitution** as the always-true project principles; specify (what/why, no tech) → plan (how) → tasks (atomic, dependency-ordered) → implement gated by a checklist → converge (code re-checked against the spec); `[NEEDS CLARIFICATION]` markers; cross-artifact consistency check |
| AWS Kiro specs | requirements as EARS-style sentences ("WHEN … THE SYSTEM SHALL …") that map 1:1 to acceptance tests |
| BMAD-METHOD | role separation (planner / implementer / QA), fresh context per story, retrospective notes |
| `cc-sdd` | per-task independent review; **discovery routing**: trivial fixes skip heavy specs, bugs get a "reproduce → fix → re-verify" loop |
| Anthropic "Claude Code best practices" | explore → plan → code → commit; give the agent a way to verify (commands in every card); course-correct early; subagents for context hygiene |
| Ralph / Aider lint-test loops | the autonomous "run tests → feed failures back → fix → repeat" loop is allowed **inside** F4/B4 for a single task, never across gates |

## 8. Skill mapping (if `superpowers` is installed)

| Stage | Skill to load |
|---|---|
| F0/F1 | `brainstorming` |
| F3 | `writing-plans` |
| F0 worktree | `using-git-worktrees` |
| F4/F5 | `subagent-driven-development` (same session) or `executing-plans` (separate session); `test-driven-development` for Agent 1; `requesting-code-review` + `receiving-code-review` for F5 |
| F6 | `verification-before-completion` |
| F7 | `finishing-a-development-branch` |
| B1–B2 | `systematic-debugging` |
| Independent tasks in parallel | `dispatching-parallel-agents` (separate worktrees only) |
