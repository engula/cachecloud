# Status — m0-secure-skeleton

**Type:** feature (Milestone M0) · **Size:** M · **Autonomy:** L1 · **Branch:** `feat/cloud-provider-vm-hosts` · **Worktree:** `/home/kerry/ws/cachecloud`

## Stages
| Stage | State | Agent | Artifact |
|---|---|---|---|
| F0 Intake | done | implementor | feature-brief.md |
| F1 Specify | done | implementor | spec.md |
| F2 Design | done | implementor | design-delta.md |
| F3 Plan | done | implementor | milestones §2 (M0.1–M0.7) |
| F4–F5 Tasks | done | A1 → A2 ✅✅ | code-review-01.md |
| F6 Verify | done | implementor | verification-log.md |

## Tasks
| # | Title | State | Agent | Reports |
|---|---|---|---|---|
| M0.1 | Module scaffold | done | A1 → A2 ✅✅ | `87be511` |
| M0.2 | Schema & local DB | done | A1 → A2 ✅✅ | `c57dd90` |
| M0.3 | Common envelope & errors | done | A1 → A2 ✅✅ | `d8e1879` |
| M0.4 | Configuration & startup checks | done | A1 → A2 ✅✅ | `b988298`, `c946a12`, `ad69cf8` |
| M0.5 | Crypto | done | A1 → A2 ✅✅ | `c77560b` |
| M0.6 | HMAC authentication | done | A1 → A2 ✅✅ | `fd9a495` + security fixes |
| M0.7 | CI parity & dependency baseline | done | A1 → A2 ✅✅ | `63796ef`, verification-log.md |

## Blockers
- none

## Decisions
- 2026-12-01 Parameterize host port & subnet env vars in `docker-compose.yml` with design defaults (`3306`, `6379`, `172.28.0.0/24`) to coexist with other local containers.
- 2026-12-01 Quote `"off"` in `application-local.yml` to prevent SnakeYAML 1.1 boolean coercion.
- 2026-12-01 Reject path-traversal/semicolon bypass attempts and signed `long` overflow in `HmacAuthFilter`, require all active profiles to be `local*` for docker mode in `StartupValidator`, and log to console on `!test & !online` in `logback-spring.xml` (per Agent 2 review).

## Follow-ups
- Proceed to Milestone M1 (Local cloud backend: SPI, mock, docker provider, minimal credentials, metadata, local-mode hygiene).
