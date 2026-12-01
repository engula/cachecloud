# Templates — every artifact an agent produces

Copy the block, fill it, keep it short (each artifact ≤ 1–2 pages unless it is a task card with code). All files live in `docs/work/<slug>/` and are committed with the branch. Placeholders use `<angle brackets>`; delete lines you do not need rather than leaving "N/A".

## 1. `feature-brief.md` (F0)

```markdown
# Feature brief — <slug>

- **Request:** <one sentence as the human phrased it>
- **Source:** <plan phase N | design §x.y | ad-hoc> — <link>
- **Size:** S | M | L   **Risk:** security-relevant? yes/no   **Autonomy:** L0 | L1 | L2
- **In scope:** <3–7 bullets>
- **Out of scope:** <bullets>
- **Acceptance (fast lane only — one scenario):** GIVEN … WHEN … THEN …
- **Open questions:** <list or "none">
- **Approvals:** scope: <who/date>
```

## 2. `spec.md` (F1)

```markdown
# Spec — <slug>

## Stories
- As an operator I want <…> so that <…>.

## Functional requirements (EARS)
- FR-1: WHEN <trigger> THE SYSTEM SHALL <behavior>.
- FR-2: …

## Non-functional requirements
- NFR-1: <performance / security / compatibility constraint, with a number where possible>

## Out of scope
- <…>

## Acceptance scenarios
- AC-1 (FR-1): GIVEN <state> WHEN <action> THEN <observable result>. → test: <TestClass#method or "manual script step n">
- AC-2 …

## Decisions
- <date> — <question> → <answer> (who)
```

## 3. `design-delta.md` (F2)

```markdown
# Design delta — <slug>

**Baseline:** matches design §<x.y> except the changes below.

## Changes
| Kind | Name | Change | Design doc section to update |
|---|---|---|---|
| class | `com.sohu.cache.cloud.<pkg>.<Name>` | add / modify: <signature + responsibility> | adaptor §<n> |
| endpoint | `<METHOD> <path>` | <request → response, status codes> | adaptor §5.3 |
| table | `<table>` | <columns / indexes>; script: `sql/1.<n>.sql` | adaptor §4 |
| config | `cpa.<…>` | <default, meaning> | adaptor §11 |
| mapper | `<Dao>.<statement>` | <sql summary> | adaptor §4.3 |
| state | `<machine>` | <transition added/changed> | adaptor §7 |

## Failure handling
- <new cloud call / DB write / input> → <error code / operation outcome>

## Risks & security notes
- <secrets, Java 8, SDK compat, dependency tree, thread-safety, filtering, logging>

## Docs to update
- [ ] design: <files + sections>  [ ] `package-readme.md`: <packages>  [ ] `AGENTS.md`: <facts>  [ ] plan status line

## Design review
- <date> Agent 2: ✅ | ❌ <issues → fixes>
```

## 4. `plan.md` (F3)

```markdown
# Plan — <slug>

## Tasks
| # | Card | Depends on | Parallelizable | Size |
|---|---|---|---|---|
| 01 | task-card-01.md — <title> | — | no | 1 h |
| 02 | task-card-02.md — <title> | 01 | no | 1.5 h |

## Feature-level verification script
```bash
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test      # expect: Tests run: N, Failures: 0
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package                               # expect: BUILD SUCCESS
# manual (mock provider running):
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh GET /v1/providers   # expect: 200, providers list
# DB checks:
#   mysql -e "select status, count(*) from cloud_provider_adaptor.cloud_operation group by status"
```

## AC coverage
- AC-1 → card 01 (test) · AC-2 → card 02 · AC-3 → verification script step 3
```

## 5. `task-card-NN.md` (F3; the unit Agent 1 receives)

```markdown
# Task card NN — <title>

**Feature:** <slug> · **Depends on:** <cards> · **Size:** <≤ 2 h> · **Security-relevant:** yes/no

## Goal
<one paragraph: the behavior this card adds, in design-doc terms>

## Files
- Create: `<paths>`
- Modify: `<paths>` (what changes, one line each)
- Tests: `<test class paths>`

## Design excerpt
<paste the section; do not link>

## RED — write the failing test(s) first
1. Test: `<TestClass>#<method>` asserting <behavior>.
2. Run: `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test -Dtest=<TestClass>`
3. Expected failure: <assertion message / "class does not compile because X is missing"> — if the test passes, the test is wrong.

## GREEN — minimal implementation
<bullets of what the smallest passing implementation does>

## REFACTOR
<what may be cleaned once green; nothing that adds behavior>

## Verify
- `… mvn -q -pl cloud-provider-adaptor test` → `Failures: 0`
- `… mvn -B package` → `BUILD SUCCESS`
- manual (if DB/API): <curl / SQL steps + expected values>

## Docs to update
- [ ] `<pkg>/package-readme.md`: <line about the new class/method>
- [ ] design `<file> §<n>`: <change>   [ ] `AGENTS.md`: <fact, or none>

## Constraints reminder
Java 8 only · Chinese comments/logs · no secrets (fixed vectors only) · no filtering changes · mock only at boundaries · `Clock` for time.

## Commit
`<lowercase sentence>` — one commit for this card (or two: tests + implementation if the card says so)
```

## 6. `impl-report-NN.md` (F4; Agent 1 → orchestrator)

```markdown
# Implementation report — card NN

**Commit:** `<sha>` on `<branch>` · **Agent:** Agent 1 (implementer) · **Date:** <date>

## What I implemented
- <bullets, in card order>

## RED
<command + failing output (assertion text) + exit code>

## GREEN
<command + passing output for the test> · <module suite line> · <reactor build line>

## Files changed
<`git diff --stat <prev>..HEAD`>

## Self-review
- completeness vs card: <ok | gaps fixed>
- YAGNI / extras: <none | removed X>
- tests verify behavior: <ok>
- constraints: Java 8 ok · comments Chinese ok · no secrets ok · no filtering change ok

## Deviations from the card
<none | what and why>

## Docs updated
<list>

## Concerns / follow-ups
<none | items for status.md → Follow-ups>
```

## 7. `spec-review-NN.md` (F5; Agent 2)

```markdown
# Spec review — card NN

**Range:** `<BASE>..<HEAD>` · **Agent:** Agent 2 (spec) · **Date:** <date>

## Missing
- <requirement → file:line or "absent">

## Extra
- <feature not in the card → file:line>

## Misunderstood
- <card says …, code does … → file:line>

SPEC: ✅ compliant | ❌ <n> issue(s)
```

## 8. `code-review-NN.md` (F5; Agent 2)

```markdown
# Code review — card NN

**Range:** `<BASE>..<HEAD>` · **Agent:** Agent 2 (quality) · **Date:** <date>

### Strengths
- <specific, with file:line>

### Issues
#### Critical (must fix)
#### Important (should fix)
#### Minor
- <each: file:line · what · why · how>

### Recommendations
- <non-blocking>

### Assessment
Ready: Yes | No | With fixes — <1–2 sentences>

Checklists walked: project ☐ security ☐ (if applicable) tests ☐ docs ☐
```

## 9. `bug-report.md` (B0)

```markdown
# Bug report — <slug>

- **Severity:** S1 | S2 | S3 | unknown  · **Route:** hotfix | full | fast lane | investigate-only
- **Environment:** local/mock | test | prod; provider: aliyun | aws | mock; auth type: <…>; version/commit: <…>
- **Symptom:** <what is observed, with the exact error text>
- **Expected:** <what should happen, with the design/spec reference>
- **Steps to reproduce:** <numbered>
- **Evidence:** requestId <…>, operation id <…>, log excerpt, HTTP status/envelope, DB rows
- **Impact / workaround:** <…>
- **Duplicates checked:** <grep terms, previous docs/work entries>
```

## 10. `rca.md` (B1–B2, finalized in B6)

```markdown
# Root cause analysis — <slug>

## Reproduction
<deterministic steps; test or script name; reproduced n times on commit <sha>>

## Evidence
<error message + stack; boundary instrumentation results; DB rows; diffs of recent changes>

## Hypotheses
1. <hypothesis> — tested by <smallest change> — result: <confirmed | refuted>
2. …

## Root cause
<one paragraph: where the wrong value/behavior originates and why>

## Why it was not caught
<missing test / wrong assumption in design §… / untested boundary>

## Proposed fix
<one change, at the source>

## Regression test
`<TestClass>#<method>` — <what it asserts>; would it have failed before the fix? <yes — how we know>

## Same pattern elsewhere?
<sibling provider / endpoints checked: <none | list → follow-ups>

## Review
- <date> Agent 2 (RCA): ✅ | ❌ <missing evidence>
- Fix verified by: <verification-log.md §…> on <date>
```

## 11. `verification-log.md` (F6 / B6)

```markdown
# Verification log — <slug>

**HEAD:** `<sha>` · **Agent:** Verifier · **Date:** <date> · **JDK:** 11.0.x

## Commands
```bash
$ <command>
<output excerpt>
exit <code>
```

## Acceptance scenarios
| AC | Evidence | Result |
|---|---|---|
| AC-1 | `HmacSignerTest#getVector` passes; suite line above | ✅ |
| AC-2 | cpa-curl step 3 returned 409 `CONFLICT` with message "…" | ✅ |
| AC-3 | — | GAP → new card 07 |

## Original reproduction (bug fixes)
<command / test> → <result: no longer reproduces>

## Notes / retrospective
- <≤ 5 lines>
```

## 12. `status.md` (orchestrator-owned board)

```markdown
# Status — <slug>

**Type:** feature | bug · **Size:** … · **Autonomy:** … · **Branch:** `<name>` · **Worktree:** `<path>`

## Stages
| Stage | State | Agent | Artifact |
|---|---|---|---|
| F0 Intake | done | orchestrator | feature-brief.md |
| F1 Specify | done | planner | spec.md (approved <who/date>) |
| F2 Design | done | planner / Agent 2 | design-delta.md ✅ |
| F3 Plan | done | planner | plan.md, cards 01–05 |
| F4–F5 Tasks | in progress | — | see tasks |

## Tasks
| # | Title | State | Agent | Reports |
|---|---|---|---|---|
| 01 | <title> | done | A1 → A2 ✅✅ | impl-report-01, spec-review-01, code-review-01 |
| 02 | <title> | in-review | A1 done → A2 | impl-report-02 |
| 03 | <title> | blocked | — | question below |

## Blockers
- <exact question for the human, with the options>

## Decisions
- <date> <decision> (<who>)

## Follow-ups
- <items found but out of scope; each becomes a card or a new feature>
```

## 13. `pr.md` (F7)

```markdown
## Summary
- <2–4 bullets: what changed, from the user's point of view>

## Design / docs
- design: <files/sections updated> · plan: <phase/status> · work dir: `docs/work/<slug>/`

## Verification
- module suite: `Tests run: N, Failures: 0` · reactor: `BUILD SUCCESS` (JDK 11)
- acceptance scenarios: all ✅ in `docs/work/<slug>/verification-log.md`
- manual checks: <curl/SQL steps performed against the mock provider>

## Review trail
- per-task spec + quality reviews: `docs/work/<slug>/*-review-*.md` · final review: ✅

## Rollout notes
- <config/env additions, SQL script to apply, feature flags>
```
