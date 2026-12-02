# Status — m4-adaptor-feature-completion

**Type:** feature (Milestone M4) · **Size:** XL · **Autonomy:** L1 · **Branch:** `feat/cloud-provider-vm-hosts` · **Worktree:** `/home/kerry/ws/cachecloud`

## Tasks
| # | Title | State | Agent | Reports |
|---|---|---|---|---|
| M4.1 | Full credential management (`STS_TOKEN`, `ASSUME_ROLE`, templates, expiry guard) | done | A1 | `2651ba5`, `1aa066c` |
| M4.2 | VPC & subnet management (`network` package + poller + active VM guard) | done | A1 | `b6ce5b7`, `1aa066c` |
| M4.3 | Launch rules, runtime launch settings, zone-labeled affinity & catalog | done | A1 | `5dccc55`, `1aa066c` |
| M4.4 | Long polling (`OperationWaitRegistry` + `DeferredResult` + batch `waitFor`) | done | A1 | `8f5c857`, `1aa066c` |
| M4.5 | Same-VPC rule (`NetworkGuard` + `InstanceMetadataDetector` + startup self-check) | done | A1 | `d7c0f11`, `1aa066c` |
| M4.6 | Error mapping & throttling (`ProviderException` 422, poller throttling skip) | done | A1 | `c54c4f3` |
| M4.7 | API documentation (Swagger `X-CPA-*` headers + module README + package readmes) | done | A1 | `819bcde`, `1aa066c` |
| M4.8 | Extended `local-loop.sh` & live regression (§12.1 steps 9 & 10) + Agent 2 sign-off | done | A1/A2 | `1b1ad00`, `verification-log.md`, `code-review-01.md` |

## Exit Gate
- **Unit tests:** `cloud-provider-adaptor` 180/180 · `cachecloud-web` 43/43 · `mvn -B clean package` green
- **Live regression:** extended `local-loop.sh` (13 steps, exit 0) · Integration §12.1 Steps 9 & 10 (exit 0)
- **Independent Review (Agent 2):** `SPEC: ✅ compliant` · `Ready: Yes` (`code-review-01.md`)

## Blockers
- none (awaiting maintainer approval at M4 exit gate before starting Milestone M5)
