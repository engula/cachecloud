# Constitution — rules that never change

Short, absolute, and checked by every reviewer. If a task card contradicts one of these, the constitution wins; fix the card.

## A. Docs first

1. **The design docs are the source of truth.** Code follows docs. If the design turns out to be wrong, update the design doc (small `design-delta.md` + edit to the design file) *before* changing code. A reviewer rejects code that silently contradicts the design.
2. **Every stage leaves an artifact** in `docs/work/<slug>/` (see `templates.md`). If it is not written down, it did not happen.
3. **Every task card lists the docs it must update** (`package-readme.md` of touched packages, design doc sections, `AGENTS.md` when module-wide facts change). The reviewer checks this list before approving.

## B. Tests first

4. **No production code without a failing test first.** Write the test, run it, *observe* the failure, paste the failing output into the implementation report. Code written before its test is deleted and rewritten from the test.
5. **A test that passes immediately proves nothing** — it is testing existing behavior. Fix the test.
6. **Bug fixes are TDD too**: failing regression test → fix → test passes → revert the fix and confirm the test fails again → restore.
7. **Tests are deterministic**: inject `java.time.Clock` for anything time-based; no `Thread.sleep`, no real network, no real cloud credentials, no real database in unit tests (the DB/API layer is verified by the manual script in the task card and logged in `verification-log.md`).
8. **Mock only at the boundaries** (`CloudProvider` SPI, `*Dao`, SDK client factories). Never mock the class under test; never assert on mock behavior as the test's purpose.

## C. Evidence first

9. **No completion claim without fresh command evidence.** "Tests pass" means: the command from the card was run in this step, its output shows 0 failures, and the output is in the report. "Should", "probably", "looks right" are not evidence.
10. **Reports are not trusted; code is.** Reviewers read the diff and run the commands themselves. Orchestrators check the git diff after every dispatched task.

## D. Root cause first

11. **No fix before root cause.** For any bug: read the full error, reproduce, check recent changes, instrument the boundaries, trace the bad value to its source. One hypothesis at a time, smallest possible change to test it.
12. **Three failed fix attempts = stop.** Escalate to a design review with the human; the architecture (or the assumption) is wrong, not the third patch.

## E. Separation of duties

13. **Agent 1 implements, Agent 2 reviews; never the same context for both.** Fresh subagent per task; fresh subagent per review.
14. **Spec compliance review before code-quality review** ("did they build exactly what was asked? nothing more, nothing less" precedes "is it well built?").
15. **One implementer per worktree.** Parallel implementers only for independent tasks, each in its own worktree/branch.
16. **Review feedback is verified, not obeyed.** The implementer checks each item against the codebase and answers with either a fix or a technical pushback (no "you're absolutely right").

## F. Scope

17. **Build exactly the task card.** No extras, no "while I'm here", no speculative abstractions (YAGNI). Found something unrelated? File it in `status.md` → `Follow-ups` and move on.
18. **Stop and ask when blocked or unclear.** Guessing is not allowed; pausing is.

## G. This project's hard constraints (from `AGENTS.md` + design docs)

19. **Java 8 API only**, Spring Boot 2.2.9, Maven; the adaptor is a `jar` module under `com.sohu.tv:cachecloud-parent`; local builds use `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64`, CI uses JDK 1.8 (`mvn -B package`).
20. **No Maven resource filtering in `cloud-provider-adaptor`** (Spring `${…}` placeholders must survive the build). `cachecloud-web` *is* filtered — never put a `${…}` placeholder there that matches a Maven property.
21. **Chinese comments, log messages and user-facing messages**; English identifiers; no comments that restate the code.
22. **Secrets never appear** in logs, tests, fixtures, docs, examples or commits — not real ones, and not in a form that could be mistaken for real. Tests use the fixed vectors from `tdd-conventions.md`.
23. **Commit style**: short lowercase sentences on `feat/*` / `fix/*` branches; never commit on `main`; never force-push; never push secrets; one logical step per commit.
24. **`cachecloud-web` changes are minimal and reuse existing APIs** (`MachineDeployCenter`, `MachineRoomDao`, the `task_queue`/`BaseTask` framework, `GeneralResponse`, `sendMessage`); no new Maven dependencies; no UI templates in v1; every change carries a manual verification script (curl + SQL) because that module has no test suite.
25. **Security-relevant code requires the security checklist**: anything touching credentials, encryption, HMAC, bootstrap user-data, logging of requests, or SQL → the reviewer walks `roles-and-handoffs.md` §4.

## H. Definitions used everywhere

- **Done (task)**: RED observed and recorded → GREEN → whole module suite green → refactor kept green → commit → report written → spec review ✅ → quality review ✅ → docs updated.
- **Done (feature / bug)**: all cards done → verification log shows every acceptance scenario → full reactor build green → human chose the finish option.
- **Blocked**: the agent cannot proceed without a decision; written in `status.md` with the exact question.
