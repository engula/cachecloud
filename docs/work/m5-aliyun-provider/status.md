# Status — m5-aliyun-provider

**Type:** feature (Milestone M5) · **Size:** L · **Autonomy:** L1 · **Branch:** `feat/cloud-provider-vm-hosts` · **Worktree:** `/home/kerry/ws/cachecloud`

## Tasks
| # | Title | State | Agent | Reports |
|---|---|---|---|---|
| M5.1 | Aliyun SDK integration & `AliyunClientFactory` + `dependency:tree` review | done | A1 | `b445d93`, `6f6b313` |
| M5.2 | `AliyunModelMapper` & identity/metadata (`verifyCredential`, regions/zones/specs/images) | done | A1 | `65730cc`, `6f6b313` |
| M5.3 | Network (VPC/vSwitch/SG), SSH key pair & `CloudInitUserData` | done | A1 | `65730cc`, `6f6b313` |
| M5.4 | VM lifecycle (`runInstances`, list/get, start/stop/reboot/delete) | done | A1 | `65730cc`, `6f6b313` |
| M5.5 | Alibaba-specific behaviours (explicit credential rule, `Starting` status, throttling) | done | A1 | `65730cc`, `6f6b313` |
| M5.6 | Documentation (`provider/aliyun/package-readme.md` + smoke runbook) & Agent 2 review | done | A1/A2 | `65730cc`, `6f6b313`, `verification-log.md`, `code-review-01.md` |

## Exit Gate
- **Unit tests:** `cloud-provider-adaptor` 197/197 · `cachecloud-web` 43/43 · `mvn -B clean package` green
- **Live local regression:** `GET /v1/providers` includes `aliyun`; extended `local-loop.sh` green (exit 0)
- **Independent Review (Agent 2):** `SPEC: ✅ compliant` · `Ready: Yes` (`code-review-01.md`)

## Blockers
- none (real-account smoke runbook documented for operator execution with test Alibaba Cloud credentials)
