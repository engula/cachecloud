# Feature Brief — m5-aliyun-provider (Milestone M5)

**Slug:** `m5-aliyun-provider`  
**Milestone:** M5 — Alibaba Cloud provider (`docs/plans/2026-12-01-milestones.md` §7)  
**Branch:** `feat/cloud-provider-vm-hosts`

## Goal
Implement the first real cloud provider behind the `CloudProvider` SPI: **Alibaba Cloud (ECS `20140526`, VPC `20160428`, STS `20150401`, `credentials-java`)**, plus the shared `CloudInitUserData` generator (`password` / `keypair` modes) used by real cloud providers.

## Scope (M5.1–M5.6)
- **M5.1 SDK & Client Factory:** Pin Java-8 compatible Aliyun OpenAPI SDK v2 versions in `cloud-provider-adaptor/pom.xml` (`ecs20140526`, `vpc20160428`, `sts20150401`, `credentials-java`), implement `AliyunClientFactory` backed by `CredentialClientRegistry` (covering `AK_SK`, `STS_TOKEN`, `ASSUME_ROLE` with `baseSource=STORED`, `RUNTIME_IDENTITY`, rejecting `ASSUME_ROLE` + `baseFromRuntime=true` with `INVALID_PARAM`), and review `dependency:tree`.
- **M5.2 Identity & Metadata:** `AliyunModelMapper` (pure SDK → normalized model mapping, status table, arch fallback, memory MB→GB `ceil`, caller identity) and `AliyunCloudProvider` identity (`STS GetCallerIdentity` with `DescribeRegions` fallback) & metadata (`DescribeRegions`, `DescribeZones`, `DescribeAvailableResource` + `DescribeInstanceTypes`, `DescribeImages`).
- **M5.3 Network, Key Pair & User Data:** `CloudInitUserData` (`#cloud-config` for `password` & `keypair` modes, Base64), wired into `VmBootstrapService` and `VmService.create()` for non-docker providers; VPC/vSwitch list/create/delete; idempotent `ensureSecurityGroup` (`cachecloud-redis-sg`); idempotent `ensureSshKeyPair` (`DescribeKeyPairs`/`ImportKeyPair`, versioned fallback `cachecloud-web-<fp8>`, never overwriting existing keys).
- **M5.4 VM Lifecycle:** `runInstances` (`ClientToken`, `KeyPairName` or discarded random 24-char `Password` when no key pair bound, `UserData` Base64, `SystemDisk`/`DataDisk`, `InternetMaxBandwidthOut`, `Amount`, `Tag`), `listInstances`/`getInstance` (with pagination & filters), `startInstance`, `stopInstance` (`ForceStop`, `StoppedMode=StopCharging`), `rebootInstance`, `deleteInstance` (`Force=true`).
- **M5.5 Alibaba-Specific Behaviours:** Explicit credential rule on `RunInstances`, `Starting` status mapping, throttling codes (`Throttling`, `Throttling.User`, `Throttling.API`, `RequestLimitExceeded`, `FlowControl`, `ServiceUnavailable`) mapped to `ProviderException(..., throttling=true)`.
- **M5.6 Documentation:** `provider/aliyun/package-readme.md` (API mapping, dependency tree notes, explicit-credential & throttling behaviour, RAM trust policy & real-account smoke runbook), updated `provider/package-readme.md` and `vm/package-readme.md`.

## Out of Scope
- AWS SDK / `provider.aws` (Milestone M6)
- Production systemd/online hardening (Milestone M6)
- Live real Alibaba Cloud API calls without operator-supplied test credentials (documented as smoke runbook; all unit tests deterministic and fully mocked, plus existing local Docker/Mock loop kept green).
