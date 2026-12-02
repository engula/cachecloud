# Status — m1-local-cloud-backend

**Type:** feature (Milestone M1) · **Size:** L · **Autonomy:** L1 · **Branch:** `feat/cloud-provider-vm-hosts` · **Worktree:** `/home/kerry/ws/cachecloud`

## Tasks
| # | Title | State | Agent | Reports |
|---|---|---|---|---|
| M1.1 | SPI, models, registries | done | A1 → A2 ✅✅ | `22807d4` + scoped cache fix |
| M1.2 | Mock provider | done | A1 → A2 ✅✅ | `d3571d0` |
| M1.3 | Dev VM image & local stack | done | A1 → A2 ✅✅ | `70493aa` |
| M1.4 | Docker engine abstraction | done | A1 → A2 ✅✅ | `15413c5` + labelFilter validation |
| M1.5 | Docker provider | done | A1 → A2 ✅✅ | `d8c425a` + managed-label guard & rollback |
| M1.6 | Credential minimal + seed | done | A1 → A2 ✅✅ | `fdcba80` + authType/role-field guards |
| M1.7 | Metadata endpoints | done | A1 → A2 ✅✅ | `6151ece` + immutable cached lists |
| M1.8 | Local-mode hygiene | done | A1 → A2 ✅✅ | `cbc65ad` + JdbcTemplate reset test |

## Blockers
- none

## Decisions
- 2026-12-01 `CredentialClientRegistry` supports `(credentialId, secretKeyHash, scopeKey, type)` so multi-region clients for the same credential coexist while secret rotation closes and evicts all scoped entries.
- 2026-12-01 `DockerCloudProvider` enforces `cpa.managed=true` on all lifecycle mutations (`start`/`stop`/`reboot`/`delete`) and pre-allocates IPs + rolls back on partial multi-container run failure.

## Follow-ups
- Proceed to Milestone M2 (VM lifecycle on the local cloud: operations engine, poller, SSH probe, VM API, `local-loop.sh`).
- M4 reminder: set `baseFromRuntime(true)` in `CredentialService.toPlainDto` for `RUNTIME_IDENTITY` / `ASSUME_ROLE(RUNTIME)` create-time verification.
