# Bug-Fix Workflow — reproduce → root cause → regression test → fix → review → close

Use this for any defect in `cloud-provider-adaptor` or the `cachecloud-web` integration code: wrong behavior, failing build, error in logs, cloud API rejection, a test that started failing. The core rules come from systematic debugging and TDD: **no fix before root cause**, **no fix without a failing regression test**, **evidence before "fixed"**. Rules that apply everywhere: [`constitution.md`](constitution.md).

```mermaid
flowchart LR
  B0[B0 Triage & route] --> B1[B1 Reproduce] --> B2[B2 Root cause] --> B3[B3 Regression test RED] --> B4[B4 Fix GREEN] --> B5[B5 Review] --> B6[B6 Verify & close]
  B2 -. hypothesis wrong .-> B1
  B2 -. 3 failed fixes .-> ESC[Escalate: design review]
  B4 -. fix fails .-> B2
  B5 -. scope/defense-in-depth issues .-> B4
```

## Routing table (decided in B0)

| Severity | Meaning | Route | Review |
|---|---|---|---|
| S1 | security (secret leak, auth bypass, cross-account mistake), data loss, cloud resources destroyed wrongly, production down | **hotfix path**: B0 → B1 → B2 (time-boxed) → B3 → B4 → B5 (one combined reviewer dispatch) → B6; fix on `fix/<slug>` from the release branch; full review of the hotfix follows within 24 h | mandatory, combined |
| S2 | functional defect, wrong status/mapping, 409/422 in the wrong place, poller stuck | full workflow | two-stage |
| S3 | cosmetic, log noise, docs, minor UX of messages | fast lane: one card, one combined review | combined |
| unknown / not reproducible | — | B1 only: gather evidence, add instrumentation, write down what was checked; do not guess a fix | RCA review only |

## B0 — Triage & route

**Owner:** Orchestrator. **Output:** `docs/work/<slug>/bug-report.md` + `status.md`, branch `fix/<slug>` (+ worktree).

| ID | Task | Done when |
|---|---|---|
| B0.1 | Write the bug report from the template: symptom, expected vs actual, environment (local/mock, real cloud, provider, auth type), `requestId`/operation id/log excerpt, first seen version/commit. | report filled |
| B0.2 | Classify severity (table above), decide the route, cap autonomy: S1/S2 → ≤ L1 (human sees the RCA before the fix); S3 → L2 allowed. | route + level recorded |
| B0.3 | Search for duplicates: `grep -rn` the error text/code in the repo and in `docs/work/*/` (a previous RCA may already explain it). | noted |
| B0.4 | Create branch + worktree; create `rca.md` from the template with empty sections. | files exist |

**Gate B0** — report complete enough that Agent 1 can try to reproduce without asking what "it" is.

## B1 — Reproduce & characterize

**Owner:** Agent 1 acting as **Investigator** (fresh subagent). **Output:** sections *Reproduction* and *Evidence* of `rca.md`.

| ID | Task | Done when |
|---|---|---|
| B1.1 | Reproduce **deterministically** with the cheapest means, in this order of preference: a unit test against the mock provider; `script/cpa-curl.sh` against a local instance with `cpa.mock.enabled=true`; local MySQL + real cloud only if the bug needs it (then record credential id, region, operation id). | exact steps written down; reproduced ≥ 2 times |
| B1.2 | Capture evidence: full error message and stack trace, HTTP status + envelope, `cloud_operation`/`cloud_vm` rows (`select id,action,status,error_code,error_message from cloud_operation where id=…`), relevant log lines with `requestId`. | evidence pasted in `rca.md` |
| B1.3 | Not reproducible? Say so, add instrumentation at the component boundary where the data gets wrong (see B2.3), re-run once, and **stop** — report what was and was not observed. | either reproduced or an evidence-gathering report |
| B1.4 | Write the minimal reproduction as a **draft** test or script (it will become the regression test in B3). | draft exists |

**Gate B1** — the bug can be triggered on demand, or the investigation is explicitly declared evidence-limited.

## B2 — Root cause (systematic debugging, phases 1–3)

**Owner:** Agent 1 (Investigator) → Agent 2 (RCA review). **Output:** `rca.md` complete.

| ID | Task | Done when |
|---|---|---|
| B2.1 | **Read the error fully**: message, stack, line numbers, provider error code (`Throttling`, `InvalidInstanceId.NotFound`, `ExpiredToken`, …), HTTP status. Note what the message already tells you. | notes in RCA |
| B2.2 | **Check recent changes**: `git log -5 -- <paths>`, `git diff <last-good-sha>..HEAD -- <paths>`, dependency changes, config changes (yml, env names), data changes (a credential rotated? an instance released by hand?). | candidate changes listed |
| B2.3 | **Instrument the boundaries** — this project's typical chains: `HmacAuthFilter → controller → service → CloudProvider → SDK → cloud`; `OperationPoller → CloudProvider → cloud`; `cachecloud-web task → client → adaptor → cloud`; `service → Dao → MySQL`. For each boundary log what enters/exits (never secrets), run the reproduction once, and read **where** the value becomes wrong. | the failing component is identified by evidence, not by intuition |
| B2.4 | **Trace the data flow backwards** from the wrong value to its origin; the fix must happen at the source, not where the symptom shows. | source identified |
| B2.5 | **Pattern analysis**: find the working sibling (the other provider implementation, the other operation action, the other auth type) and list every difference; read the reference completely (design doc section + the sibling code) before concluding. | differences listed |
| B2.6 | **One hypothesis**, written as "I think X is the root cause because Y (evidence)". Test it with the **smallest possible change** (a log line, a unit test, a one-line patch that you then revert). Confirmed → proceed; not confirmed → new hypothesis, do not stack patches. | hypothesis confirmed or replaced |
| B2.7 | Write the RCA conclusion: root cause, why it was not caught (missing test? wrong assumption in the design?), the proposed fix (one change), and whether the same pattern exists elsewhere (sibling provider, other endpoints). | RCA sections complete |
| B2.8 | **RCA review** by Agent 2 (dispatch prompt `roles-and-handoffs.md` §3.5): Is the cause *evidenced* or guessed? Is the fix at the source? Is it one change? Would the proposed regression test have caught the original bug? Loop until ✅. | `rca.md` review note ✅ |

**Gate B2 (RB2)** — RCA reviewed ✅. Human sees the RCA for S1/S2 before B4 (autonomy ≤ L1).

**Stop rule**: if the fix attempts reach three without success, stop — that is an architecture or assumption problem; escalate to a design review with the human (constitution §D).

## B3 — Regression test (RED)

**Owner:** Agent 1 (Implementer). **Output:** the failing test + recorded output in `impl-report-01.md`.

| ID | Task | Done when |
|---|---|---|
| B3.1 | Turn the draft reproduction into a proper unit test that fails **because of the bug** (not because of a typo or missing class). Name it after the behavior (`rejectsNonceReusedByAnotherClient`, `mapsPendingToStartingOnStart`). | test written |
| B3.2 | Run it; confirm it fails for the expected reason; paste the output into the implementation report. | RED recorded |
| B3.3 | If the bug cannot be expressed as a unit test (DB mapper SQL, cloud behavior, `cachecloud-web` code without test infra), write the **manual regression script** (curl sequence + SQL + expected values) that the card will use instead, and say so in the report. | test or script exists |

**Gate B3** — a failing regression test (or its manual equivalent) exists and is recorded.

## B4 — Fix (GREEN)

**Owner:** Agent 1. **Output:** minimal fix, commit, `impl-report-01.md`.

| ID | Task | Done when |
|---|---|---|
| B4.1 | Implement **one** change addressing the root cause. No refactoring, no "while I'm here", no extra defensive branches that the RCA did not justify. | diff is minimal |
| B4.2 | Run the regression test → passes; run the whole module suite → green; record both. | GREEN recorded |
| B4.3 | **Revert-check**: temporarily revert the fix (`git stash` or `git revert --no-commit`), run the regression test → it **must fail**; restore the fix → passes. Record both runs. This proves the test guards the bug. | recorded |
| B4.4 | If the fix does not work: do not add a second fix on top — go back to B2 with the new information. | — |
| B4.5 | Update docs: the design doc's risk table (new risk / changed mitigation), `package-readme.md` notes, the plan if it encodes the wrong assumption. | docs updated |
| B4.6 | Commit (`fix <what> on <where>` style lowercase sentence) + report. | commit sha |

**Gate B4** — regression test green, suite green, revert-check recorded, docs updated.

## B5 — Review

**Owner:** Agent 2 (two dispatches; one combined for S1/S3).

| ID | Task | Done when |
|---|---|---|
| B5.1 | **Spec review against the RCA**: does the change fix *exactly* the identified cause? Any scope creep? Is the regression test asserting the behavior, not the implementation? | ✅ |
| B5.2 | **Quality + defense-in-depth review**: project checklist (`roles-and-handoffs.md` §4); plus the two debugging questions — should validation also exist one layer earlier (e.g. `CredentialService.loadDto` *and* the poller), and is the error message actionable for an operator (Chinese, names the id/field)? Missing depth → Important, not Critical, unless the constitution's security rules apply. | no open Critical/Important |
| B5.3 | Fix loops as in the feature workflow (F5.2/F5.4). | ✅ |

**Gate B5** — both reviews ✅.

## B6 — Verify & close

**Owner:** Verifier or orchestrator (S3). **Output:** `verification-log.md`, closed `status.md`.

| ID | Task | Done when |
|---|---|---|
| B6.1 | Run the verification: module suite, full reactor build (`mvn -B package`), and the original reproduction from B1 against the fixed code (unit test, or the manual script with the mock provider / real environment). Paste outputs. | original symptom no longer reproducible — evidenced |
| B6.2 | **Sibling-pattern scan**: apply the RCA's "same pattern elsewhere?" answer — if yes, file task cards (fast lane) for the sibling locations in `status.md` → *Follow-ups*, or fix them in this branch if they are one-liners covered by the same regression test. | follow-ups filed or fixed |
| B6.3 | Finalize `rca.md` (status: fixed, verification reference), close `status.md`, finish the branch via the four options (`finishing-a-development-branch` rules; hotfix branches go through PR review within 24 h). | done |

## What counts as "fixed"

- The regression test failed before and passes after, and fails again when the fix is reverted (B4.3).
- The original reproduction no longer triggers (B6.1).
- The module suite and the reactor build are green on the final tree.
- The RCA explains the cause with evidence and names the missing test that let it through.
- Sibling occurrences are either fixed or filed.

A worked example (nonce cache keyed per client): [`examples.md`](examples.md) §2.
