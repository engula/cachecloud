# Status — m6-aws-provider-and-production-readiness

**Type:** feature (Milestone M6) · **Size:** XL · **Autonomy:** L1 · **Branch:** `feat/cloud-provider-vm-hosts` · **Worktree:** `/home/kerry/ws/cachecloud`

## Tasks
| # | Title | State | Agent | Reports |
|---|---|---|---|---|
| M6.1 | AWS SDK v2 integration & `AwsClientFactory` + `dependency:tree` review | in_progress | A1 | — |
| M6.2 | `AwsModelMapper` & identity/metadata (`getCallerIdentity`, regions/zones/specs/images) | todo | A1 | — |
| M6.3 | Network (VPC/subnet/SG) & SSH key pair (`describeKeyPairs`/`importKeyPair`) | todo | A1 | — |
| M6.4 | VM lifecycle (`runInstances` incl. `NetworkInterfaces`, list/get, start/stop/reboot/terminate) | todo | A1 | — |
| M6.5 | Production profile hardening (`application-online.yml`, Logback masking, systemd units & runbook) | todo | A1 | — |
| M6.6 | Full regression, penetration-style security checks & Agent 2 security review | todo | A1/A2 | — |
| M6.7 | Documentation complete (`provider/aws/package-readme.md`, READMEs, `AGENTS.md`) | todo | A1 | — |

## Blockers
- none
