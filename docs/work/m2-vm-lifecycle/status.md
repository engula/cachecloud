# Status — m2-vm-lifecycle

**Type:** feature (Milestone M2) · **Size:** L · **Autonomy:** L1 · **Branch:** `feat/cloud-provider-vm-hosts` · **Worktree:** `/home/kerry/ws/cachecloud`

## Tasks
| # | Title | State | Agent | Reports |
|---|---|---|---|---|
| M2.1 | Operations engine | done | A1 → A2 ✅✅ | code-review-01, verification-log |
| M2.2 | Poller & SSH probe | done | A1 → A2 ✅✅ | code-review-01, verification-log |
| M2.3 | VM service & controller (minimal) | done | A1 → A2 ✅✅ | code-review-01, verification-log |
| M2.4 | Power actions & delete on containers | done | A1 → A2 ✅✅ | code-review-01, verification-log |
| M2.5 | Sync & IP reuse | done | A1 → A2 ✅✅ | code-review-01, verification-log |
| M2.6 | Host-pool write-back & delete guard | done | A1 → A2 ✅✅ | code-review-01, verification-log |
| M2.7 | Local-loop verification script | done | A1 → A2 ✅✅ | code-review-01, verification-log |

## Exit Gate
- `SPEC: ✅ compliant`, `Ready: Yes` (Agent 2 Round 2)
- 136/136 unit tests green, `mvn -B package` green, `script/local-loop.sh` exit 0 against live Docker + MySQL
- Ready for maintainer approval to proceed to Milestone M3 (`cachecloud-web` integration).

## Blockers
- none
