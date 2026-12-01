# Milestones — local dev model first

| | |
|---|---|
| Version | 0.1 (draft) |
| Date | 2026-12-01 |
| Status | **Agreed 2026-12-01** — sequencing (local dev model first), the credential split (only `RUNTIME_IDENTITY`/`AK_SK` + seed in M1, STS/assume-role in M4) and the effort estimates were accepted by the maintainer |
| Companion documents | Plan (scope, design summaries, work packages): `docs/plans/2026-12-01-cloud-provider-adaptor-plan.md` · Adaptor design: `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` · Integration design: `docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md` · Agent workflows: `docs/ai-workflow/` |

**Ordering principle.** The Docker-backed local dev mode (adaptor design §3.12) is built *first*, so the complete chain — adaptor API → operations/poller → SSH bootstrap → `cachecloud-web` registration → Redis deployed by `wget` on a container → release — runs end to end on a developer machine before any cloud SDK is wired in. Everything after that is either "complete the adaptor's feature set" (still verified locally with the docker/mock providers) or "swap in a real cloud behind the same SPI". The plan's work packages (its §17 "phases") are unchanged in content; this document only re-sequences them into milestones and gives each one an exit criterion that can be demonstrated.

---

## 1. Milestone overview

| Milestone | Name | Goal | Demonstrated by (exit) | Plan work packages | Tasks |
|---|---|---|---|---|---|
| **M0** | Secure skeleton | The module builds, starts locally, authenticates requests, owns its schema | Unsigned request → 401, signed `GET /v1/providers` → 404 (passes auth filter, controller comes in M1.7); `/actuator/health` UP; `mvn -B package` green | 0, 1 | 7 |
| **M1** | Local cloud backend | `CloudProvider` SPI + mock + **docker provider**: containers with static IPs and the CacheCloud SSH user, behind the same interface as the clouds will be | `GET /v1/providers` → `docker`; `/v1/local/status` shows image + network; `docker run` through the provider creates an SSH-able container; canned catalog + seeded `local-docker` credential | 2, 2b, 3 (minimal) | 8 |
| **M2** | VM lifecycle on the local cloud | Operations engine (poller, SSH probe) and the VM API working against containers | `POST /v1/vms` → 202 → `SUCCESS` in seconds → `ssh cachecloud-open@172.28.0.11`; list/get/sync/stop/start/reboot/delete; host-pool write-back; `/v1/local/reset` | 5, 8 (minimal) | 7 |
| **M3** | cachecloud-web integration + full local loop | The existing project provisions, registers, deploys Redis on, and releases a container — nothing manual in between | Integration design §12.1 checklist steps 1–8 pass on one machine | 10 | 7 |
| **M4** | Adaptor feature completion (cloud-agnostic) | Everything the API promises that does not need a real cloud, verified with docker/mock | All four auth types with validation/verify/audit; VPC/subnet sync + guards; launch rules, estimates, prices; long polling; same-VPC rule strict (negative test locally); error mapping | 3 (rest), 4, 5 (long poll), 8 (rules), 9 (error mapping) | 8 |
| **M5** | Alibaba Cloud provider | Real ECS/VPC behind the SPI | Real-account smoke: AK/SK and `ram_role_arn` credentials, catalog, key-pair import, SG, create → SSH → stop → delete | 6 | 6 |
| **M6** | AWS provider + production readiness | Real EC2 behind the SPI; co-located production runbook; hardening | Real-account smoke incl. cross-account `ASSUME_ROLE` and `STS_TOKEN` expiry; `online` profile refuses docker mode and mismatching home network; docs complete | 7, 9 (rest) | 7 |
| M7 | Optional / future | UI tab, reconciliation job, token broker, Redis pre-install, SSH key rollout | — | — | — |

Sizes are in tasks (one task ≈ one feature-workflow run of 1–5 task cards, see `docs/ai-workflow/feature-workflow.md`). Rough effort: M0 3–4 days, M1 5–6, M2 4–5, M3 6–8, M4 8–10, M5 6–8, M6 6–8 (single experienced engineer; agents execute tasks, humans gate milestones).

```mermaid
flowchart LR
  M0[M0 Secure skeleton] --> M1[M1 Local cloud backend]
  M1 --> M2[M2 VM lifecycle on docker]
  M2 --> M3[M3 cachecloud-web integration<br/>full local loop]
  M3 --> M4[M4 Feature completion]
  M4 --> M5[M5 Alibaba Cloud]
  M4 --> M6[M6 AWS + production readiness]
  M5 --> M7[M7 Optional]
  M6 --> M7
```

The **local dev model track is M0 → M3**. M4–M6 can start only after M3's exit demo, because every later feature is verified through the local loop.

---

## 2. M0 — Secure skeleton

**Goal**: a deployable, authenticated, tested module with its schema, before any cloud logic. **Out of scope**: anything provider-specific.

| ID | Task | Deliverables | Design refs | Verification |
|---|---|---|---|---|
| M0.1 | Module scaffold | root `pom.xml` module entry; `cloud-provider-adaptor/pom.xml` (Boot BOM, `spring-boot-starter-web/validation/jdbc/actuator/test`, `mybatis-spring-boot-starter` **2.1.4**, HikariCP 3.3.1, mysql driver, lombok, guava, springfox, junit; `log4j-api` excluded; `maven-surefire-plugin` **2.22.2** with `skipTests=false`; **no resource filtering**; `spring-boot-maven-plugin` repackage, executable); `CloudProviderAdaptorApplication`; `application.yml` + `application-{local,test,online}.yml` (local: docker defaults, `enforce-mode=off`, `server.address=0.0.0.0`); `logback-spring.xml`; `package-readme.md` for every package; module `README.md` | plan §4, §5; design §2.2, §11 | `mvn -q -pl cloud-provider-adaptor clean package` → jar; `unzip -p … application.yml` shows untouched `${…}` placeholders (live boot + `/actuator/health` verified with M0.2 DB up) |
| M0.2 | Schema & local DB | `sql/1.0.sql` (7 tables incl. `cloud_launch_setting`, utf8mb4, user grant comment; `cloud_vm.instance_id DEFAULT NULL`, `create_operation_id`, `placement_role`); `docker/docker-compose.yml` with `mysql` (both schemas) + `redis` (for cachecloud-web task logs) + bridge network `cpa-devnet` (`172.28.0.0/24`); apply locally | design §4 | tables present in `cloud_provider_adaptor`; jar boots with `local` profile against it; `curl :8889/actuator/health` → `{"status":"UP"}` |
| M0.3 | Common envelope & errors | `ApiResponse`, `ErrorCode` (`OK(200)`, `VPC_MISMATCH`, `CREDENTIAL_*`, …), `CpaException`, `PageResult`, `GlobalExceptionHandler`, `RequestIdFilter` — TDD | design §3.3, §9 | `GlobalExceptionHandlerTest` (validation → 400 list, `CpaException` → code, `Exception` → 500 + requestId); `RequestIdFilterTest` |
| M0.4 | Configuration & startup checks | `CpaProperties` (all groups), `VmRules`, `StartupValidator` (encrypt key, ≥1 client, bootstrap per ssh mode, AWS regions, docker only on `local*`; home-network checks wired but inert while `enforce-mode=off`), `SwaggerConfig`, `SchedulingConfig` | design §3.2, §11 | `StartupValidatorTest` (missing key / short key / docker on `online` → refuse); `GET /v2/api-docs` loads |
| M0.5 | Crypto | `CredentialCipher`, `AesGcmCredentialCipher`, `SecretFingerprint` — TDD with the fixed test key | design §3.5, §8 | `CredentialCipherTest`, `SecretFingerprintTest` |
| M0.6 | HMAC authentication | `HmacSigner` (fixed vectors), `NonceCache` (per-client keying), `CachedBodyRequestWrapper`, `HmacAuthFilter` (bypass list), `ClientKey`; `script/cpa-curl.sh` | design §3.4, §5.2 | `HmacSignerTest` (both vectors), `NonceCacheTest`, `HmacAuthFilterTest` (every 401 reason, bypass, `cpa.client`), `CachedBodyRequestWrapperTest`; live: unsigned → 401, `bash script/cpa-curl.sh GET /v1/providers` → 404 (not 401; controller added in M1.7) |
| M0.7 | CI parity & dependency baseline | `mvn -B package` on JDK 11 locally; `mvn dependency:tree` recorded in the module README; AGENTS.md note (module, ports 8081/8889, tests exist only here) | plan §4, `AGENTS.md` | CI workflow (JDK 1.8) green on push |

**Exit checklist**: ☐ reactor build green ☐ module tests green ☐ health UP ☐ 401/404 behaviour shown with `cpa-curl.sh` ☐ schema applied ☐ AGENTS.md updated.

---

## 3. M1 — Local cloud backend (SPI, mock, docker provider)

**Goal**: the provider layer exists and the **docker provider** can create, inspect and remove containers that look like VMs — through the same `CloudProvider` interface the clouds will implement later. **Out of scope**: VM API and operations (M2), real clouds (M5/M6).

| ID | Task | Deliverables | Design refs | Verification |
|---|---|---|---|---|
| M1.1 | SPI, models, registries | `CredentialAuthType`, `CloudCredential`, `CloudProvider`, `ProviderException`, `CallerIdentity`, models (`Region`, `Zone`, `InstanceSpec`, `Image`, `Vpc`, `Subnet`, `VmInstance`, `RunVmRequest`, `VmFilter`, `SecurityGroupSpec`, `SshKeyPairRef`, `VmStatus`), `CloudProviderRegistry`, `CredentialClientRegistry` | design §3.6 | `CloudProviderRegistryTest`, `CredentialClientRegistryTest` |
| M1.2 | Mock provider | `MockCloudProvider` (stateful fake for unit tests and API-shape checks) | design §3.11 | unit tests use it; `cpa.mock.enabled=true` lists `mock` |
| M1.3 | Dev VM image & local stack | `docker/dev-vm/Dockerfile` + `entrypoint.sh` (ubuntu 22.04, sshd, wget/tar/procps, CacheCloud dirs, cloud-init equivalent from env); `docker-compose.yml` gains `cpa-dev-repo` (nginx, bind mount `docker/repo/`); `docker/README.md` runbook | design §3.12, §12.2, §12.3 | `docker build -t cpa-dev-vm:ubuntu-22.04 …`; `docker run` + `ssh cachecloud-open@<ip>` (password `cachecloud-open`) by hand; key-mode variant works with a dev RSA key |
| M1.4 | Docker engine abstraction | `DockerEngine` interface, `DockerCliEngine` (`ProcessBuilder`, `--format {{json .}}`, Jackson, timeouts, fixed argument vectors), `FakeDockerEngine` (test), recorded `inspect`/`ps` JSON fixtures | design §3.12 | `DockerCliEngineTest` parses fixtures; argument-vector safety test; `FakeDockerEngine` mirrors the interface |
| M1.5 | Docker provider | `DockerCloudProvider` (lifecycle mapping, labels `cpa.managed=true/vmId/operation/zone/role`, `ensureNetwork`, `ensureSecurityGroup` no-op, `ensureSshKeyPair` local ref), `DockerBootstrap` (env per ssh mode), `DockerModelMapper`, `IpAllocator` (static IPs from `172.28.0.11`), canned region `local` / logical multi-AZ zones `devnet-1,devnet-2` (`subnet-devnet-1`, `subnet-devnet-2`, alias `subnet-devnet`) / specs / images | design §3.12, §3.7 (canned specs), §10 (docker dev-only) | `DockerModelMapperTest`, `IpAllocatorTest`, `DockerBootstrapTest`, `DockerCloudProviderTest` with `FakeDockerEngine`; live: with `local` profile, `docker network inspect cpa-devnet` exists after first use; a `runInstances` call creates a reachable container with `cpa.zone` / `cpa.role` labels |
| M1.6 | Credential minimal + seed | `CloudCredential`, `CloudAuditLog` entities/DAOs/mappers; `CredentialService` subset: `create` for `RUNTIME_IDENTITY` and `AK_SK` (encrypt, fingerprint duplicate → 409, audit), `page`/`get` masked, `delete` guard, `loadDto`; auto-seed `local-docker` (`RUNTIME_IDENTITY`) when docker mode is on; `CredentialController` CRUD subset; `AuditLogService` | design §3.13 (AK_SK and RUNTIME_IDENTITY rows only), §4 | `CredentialServiceTest` (subset), `AuditLogServiceTest`; live: `GET /v1/credentials` shows `local-docker`; create/list/delete an `AK_SK` credential against the mock provider |
| M1.7 | Metadata endpoints | `MetadataService` (TTL cache), `MetadataController`: `GET /v1/providers`, `…/regions`, `…/zones`, `…/specs` (docker canned specs with `eligible` flags: `dev-1vcpu-2gb` below floor, `dev-2vcpu-4gb-arm` arch-not-allowed), `…/images` | design §3.6, §3.7, §5.3 | `MetadataServiceTest`; live: `cpa-curl.sh GET /v1/providers` → `docker`; specs/images return the canned lists |
| M1.8 | Local-mode hygiene | `LocalController`: `GET /v1/local/status` (image, network, used IPs, CLI version), `POST /v1/local/reset` (removes `cpa.managed=true` containers) | design §3.12 | `LocalControllerTest`; live: status before/after a manual container; reset removes only labelled containers |

**Exit checklist**: ☐ `GET /v1/providers` lists `docker` ☐ image built and documented ☐ container created through the provider has a static IP and accepts SSH as `cachecloud-open` ☐ `local-docker` credential seeded ☐ catalog endpoints answer ☐ `/v1/local/status` and `/reset` work ☐ all M1 unit tests green.

---

## 4. M2 — VM lifecycle on the local cloud

**Goal**: the adaptor's VM API and its asynchronous operations work end to end against containers: create → poller → SSH probe → `SUCCESS`; power actions; delete guard; host-pool write-back. **Out of scope**: launch rules beyond the basics (M4), cachecloud-web (M3).

| ID | Task | Deliverables | Design refs | Verification |
|---|---|---|---|---|
| M2.1 | Operations engine | `CloudOperation` entity/DAO/mapper; `OperationAction`; `OperationService.submit` (running-op guard → 409, `PENDING → RUNNING/FAILED`, `REBOOT_VM` not polled); `OperationController` short poll | design §3.18, §7.2 | `OperationServiceTest`; `OperationControllerTest` (MockMvc) |
| M2.2 | Poller & SSH probe | `OperationPoller` (grouping by credential/region, batch `CREATE_VM` via `cloud_vm.create_operation_id`, docker status mapping, `CREATE_VM` needs every VM `RUNNING` + probe, timeout from `create_time`, expired-credential branch inert until M4), `SshProbe` (`Socket`, mock short-circuit) | design §3.18, §3.15, §8 | `OperationPollerTest` (single & batch create → probe → SUCCESS; timeout; delete-gone; one call per group), `SshProbeTest` (`ServerSocket` on port 0) |
| M2.3 | VM service & controller (minimal) | `CloudVm` entity/DAO/mapper; `VmService.create` (count 1–10, `PostPaid`, instance type must be a canned docker spec, `subnet ∈ vpc` checked live via `provider.listSubnets()` until M4.2 adds `cloud_subnet` DB lookup, `ZonePlanner` single zone), `estimate` stub, `page`, `get(refresh)`, `getByIp`, `sync`, power actions, `delete` guard on `REGISTERED`, `updateHostPool`; `VmBootstrapService` (docker env, SG no-op), `SshKeyPairService` (docker → local ref, cache), `VmController` | design §3.15, §3.17 (docker part), §5.3, §6.3, §6.7 | `VmServiceTest` (guards), `VmControllerTest`; live with `bash script/cpa-curl.sh`: `POST /v1/vms` (design §12.2 body) → 202 → `GET /v1/operations/{id}` `SUCCESS` within ~5 s → `GET /v1/vms/{id}` `RUNNING`, `privateIp=172.28.0.11` → `ssh` works |
| M2.4 | Power actions & delete on containers | `stop`/`start`/`reboot`/`delete` mapped to `docker stop/start/restart/rm -f` through operations; static IP preserved across stop/start | design §3.12, §6.5 | live: stop → `STOPPED`, container `exited`; start → `RUNNING`, same IP; delete → container gone, row `TERMINATED` |
| M2.5 | Sync & IP reuse | `sync` for the docker network (adopt unlabelled? no — adopt `cpa.managed` rows only; refresh status); released IP returns to the pool; new VM may reuse it | design §3.15, §3.12 | `VmServiceTest` sync rules; live: delete VM at `.11`, create again → `.11` |
| M2.6 | Host-pool write-back & delete guard | `PUT /v1/vms/{id}/host-pool`; `DELETE_VM` on `REGISTERED` → 409 unless `force` | design §3.15, §7.3 | live: write-back `REGISTERED` → delete → 409; with `force` → 202 |
| M2.7 | Local-loop verification script | `script/local-loop.sh`: start adaptor, create N VMs, wait for operations, SSH-probe each, power-cycle, release, reset — the reusable demo for every later milestone | design §12.2 | script runs clean on a Linux box with Docker; output archived as the M2 verification log |

**Exit checklist**: ☐ `POST /v1/vms` → `SUCCESS` in seconds on containers ☐ SSH into a created container ☐ stop/start keeps the IP ☐ delete honours the host-pool guard ☐ `local-loop.sh` green ☐ unit tests green.

---

## 5. M3 — cachecloud-web integration and the full local loop

**Goal**: the existing project uses the adaptor: provision → register → Redis deployed by `wget` on a container → release, all through cachecloud-web, nothing manual in between. **Out of scope**: UI, real clouds, strict network mode.

| ID | Task | Deliverables | Design refs | Verification |
|---|---|---|---|---|
| M3.1 | Client foundation in cachecloud-web | `CloudAdaptorConfig` + `CloudAdaptorProperties` (incl. `defaults`, `home-vpc-id`), `cloudAdaptorRestTemplate` with HMAC interceptor, `HmacSigner` (copy, shared vector), `CloudAdaptorException`, VOs in `web/vo/cloud/`, `CloudProviderAdaptorClient` | integration §4.1–4.3, §11; design §3.4 | decision on tests (`tdd-conventions.md` §9) applied; `HmacSignerTest` vectors; a signed `listProviders()` call succeeds against the local adaptor |
| M3.2 | `CloudVmService` mapping & guards | `preview` (preselections + `estimate`), `provision`, `planDeploy` (zone-labeled primary/replica/sentinel affinity via `rack` + `extra_desc` `role=`), `listVms` join, `ensureRoom`, `toMachineInfo`, `registerToHostPool` (SSH check → room → `addMachine` → write-back), `unregisterFromHostPool`, `notifyMachineRemoved` | integration §4.4, §5 (incl. §5.4) | unit tests (if enabled) or script: room `docker-devnet-1` (≤ 20 chars) created; `machine_info` row with `mem=4, cpu=2, disk=40, dis_type=1, rack=devnet-1, extra_desc vmId=... role=...`; conflict on an IP online for another vmId; unregister blocked while an instance exists; `planDeploy` pairs primary/replica across zones |
| M3.3 | Task jobs | `CloudVmProvisionTask` (6 steps, resume keys), `CloudVmReleaseTask` (6 steps, `waitFor=all` placeholder until M4 long poll → short poll meanwhile), `TaskService`/`TaskServiceImpl` factories, `TaskConstants` | integration §4.5 | `/manage/task/flow?taskId=` shows each step; a forced `checkSsh` failure then re-run resumes at `checkSsh` |
| M3.4 | Controller & wiring | `CloudVmManageController` (17 endpoints, incl. `POST /planDeploy`), `spring-mvc.xml` interceptor mappings `/manage/cloudVm/*`, `/**`, yml block per profile (`local,test,online,open`), optional `MachineManageController.doDelete` hook | integration §4.6, §8, §9 | under `test`/`open` profile (or MockMvc, since `local` auto-resolves to `admin`): unauthenticated `GET /manage/cloudVm/list` → login redirect; authenticated → list; `/manage/machine` delete writes back `REMOVED` (hook) |
| M3.5 | Redis binaries repository for the loop | `cpa-dev-repo` populated under `docker/repo/redis/` with `<name>-make.tar.gz` tarballs referenced by `system_resource`; `system_resource` repository URL (`type=1`) → `http://cpa-dev-repo` (no `/redis` suffix); documented in `docker/README.md` | integration §12.1 step 2; design §12.3 | from inside a container `wget http://cpa-dev-repo/redis/<name>-make.tar.gz` succeeds |
| M3.6 | End-to-end local loop | run integration design §12.1 checklist steps 1–8 (provision 2 → register → deploy standalone Redis from the UI → release guard → release → power cycle → reset) | integration §6, §12.1 | all steps pass; `verification-log.md` with pasted outputs; Redis `GOOD`, machine stats collected |
| M3.7 | Docs & footprint review | package readmes (`web.controller`, `web.service`, `web.vo`, `task`, `task.tasks`, `configuration`), `AGENTS.md` (endpoints, config, co-located topology, sibling project), change-footprint review against integration §1.4 | integration §9; plan §17 phase 10 | `mvn -B package` → war; placeholder check; review sign-off |

**Exit checklist**: ☐ provision through `/manage/cloudVm/provision` registers two containers into `machine_info` ☐ a Redis app deployed from the UI runs on a container (binary fetched from `cpa-dev-repo`) ☐ release guarded while Redis runs, succeeds after offline ☐ war builds, readmes/AGENTS.md updated. **This is the "local dev model" demo.**

---

## 6. M4 — Adaptor feature completion (cloud-agnostic, verified locally)

**Goal**: everything the API promises that does not need a real cloud. Verified with the docker and mock providers; real-account verification happens in M5/M6.

| ID | Task | Deliverables | Design refs | Verification |
|---|---|---|---|---|
| M4.1 | Full credential management | `STS_TOKEN` and `ASSUME_ROLE` (validation matrix, defaults, `externalId` generation, `baseSource` rules, `baseSource=RUNTIME` rejected on aliyun), verify-on-create (`GetCallerIdentity` via provider; mock/docker → synthetic identity), `verify`/`reset`, `AssumeRoleTemplateService`, STS expiry guard (`CREDENTIAL_EXPIRED`/`EXPIRING`, poller branch), masking complete, audit for all actions | design §3.13, §3.6, §9 | `CredentialServiceTest` full matrix; `AssumeRoleTemplateServiceTest`; live (mock): create one credential per auth type, 422 on invalid verify, 409 duplicates/expired token, template contains `sts:ExternalId` |
| M4.2 | VPC / subnet management | `CloudVpc`/`CloudSubnet` entities, `NetworkService` (sync/adopt `managed=0`, create/delete through operations), controllers; docker: single network adopted on first `sync`, `createVpc` is a no-op/409 in docker mode | design §3.14, §5.3, §6.6 | `NetworkServiceTest`; live (docker): `POST /v1/vpcs/sync` adopts `vpc-local`; delete of an adopted row → 409 |
| M4.3 | Launch rules, runtime launch settings, zone-labeled affinity & catalog | `InstanceCatalogService` (availability/eligibility incl. `allowed-families` → `FAMILY_NOT_ALLOWED`/prices), `InstanceSpecSelector`, `LaunchRequestValidator` (all problems at once, incl. per-zone `subnet.zoneId == slot.zoneId`, `STRICT_ROLE_ZONE` disjoint-zone check, `validateLaunchDefaults`), `LaunchSettingService` + `LaunchSettingController` (`GET/PUT /v1/launch-settings`, `cloud_launch_setting` per `DEFAULT\|DATA\|SENTINEL`, save-time live validation + audit) + `cachecloud-web` `/manage/cloudVm/launchSettings` proxy, `ZonePlanner` (`ZonePlan` primary/replica slot & subnet assignment + `zoneSubnets` round-robin), `PriceTable` + `price-table.json`, `POST /v1/vms/estimate`, `POST /v1/prices/reload`, docker specs incl. below-floor and arm64 entries | design §3.7, §4.2, §5.3; integration §4.4, §5.4, §8 | `InstanceSpecSelectorTest` (ported matrix), `LaunchRequestValidatorTest`, `LaunchSettingServiceTest` (invalid save rejected without persisting; `DATA`/`SENTINEL`/`DEFAULT` fallback chain), `ZonePlannerTest` (primary/replica role & subnet pairing, anti-affinity), `PriceTableTest`, `InstanceCatalogServiceTest`; live: `PUT /v1/launch-settings` updates default type without restart and rejects below-floor/unknown type with 400; ineligible spec → 400 with reason; `estimate` returns per-slot `zoneAssignments` with `placementRole` and `projectedMonthlyCost`; integration §12.1 step 10 (`devnet-1` `PRIMARY` + `devnet-2` `REPLICA` + `planDeploy`) passes |
| M4.4 | Long polling | `OperationWaitRegistry`, `OperationController` `waitSeconds` / `ids` / `waitFor`, poller wake-up, `wait-max-seconds` bound | design §3.18 | `OperationWaitRegistryTest`, `OperationControllerTest` (async); live: `GET /v1/operations/{id}?waitSeconds=30` returns within one tick of completion; `31` → 400; `cachecloud-web` tasks switch to long poll (`waitSeconds=30`, read timeout 45 s) |
| M4.5 | Same-VPC rule (strict) | `NetworkGuard`, `InstanceMetadataDetector` (+ aliyun/aws metadata paths with recorded fixtures), startup self-check, check points in `VmService`/`NetworkService`, SG defaults from `home.private-ip`; cachecloud-web `preview` pre-check | design §3.16; integration §3.5 | `NetworkGuardTest`, `InstanceMetadataDetectorTest`; live: integration §12.1 step 9 (`VPC_MISMATCH` locally with `enforce-mode=strict`) |
| M4.6 | Error mapping & throttling | `ProviderException` → 422 payload for every provider call, poller throttling → skip tick, `request_json` whitelist, `GlobalExceptionHandler` for async endpoints | design §9 | tests with a fake throwing provider; live (mock): forced provider error → 422 payload |
| M4.7 | API documentation & schemas | springfox covers all `/v1/**` endpoints incl. `X-CPA-*` headers; request/response examples in the module README | design §3.2, §5 | `/swagger-ui.html` try-out works for every endpoint (with HMAC headers) |
| M4.8 | Feature-complete local regression | `script/local-loop.sh` extended: all auth types, VPC sync, launch rules, estimates, long poll, strict-mode negative, release | design §14; integration §12.1–12.2 | script green; M4 verification log |

**Exit checklist**: ☐ every `/v1` endpoint in design §5.3 exists and is tested ☐ `local-loop.sh` (extended) green ☐ integration §12.1 step 9 passes ☐ no cloud SDK code yet.

---

## 7. M5 — Alibaba Cloud provider

**Goal**: real ECS/VPC behind the SPI; the first real cloud. Everything is still verified through the same local loop (mock/docker) plus one real-account smoke test per feature.

| ID | Task | Deliverables | Design refs | Verification |
|---|---|---|---|---|
| M5.1 | SDK integration & client factory | `aliyun.sdk.version`, `credentials-java`, `AliyunClientFactory` (per auth type → `credentials-java` `Config`, `teaopenapi` `Config.setCredential`, endpoint rule, timeouts, cache in `CredentialClientRegistry`); `dependency:tree` review (okhttp4/kotlin) | design §2.4, §3.8, §3.10 | `AliyunClientFactoryTest` (provider type per auth type, no network); build green on JDK 8 CI |
| M5.2 | Identity & metadata | `verifyCredential` (`GetCallerIdentity`, fallback `DescribeRegions`), regions/zones, instance specs with zone availability (`DescribeAvailableResource` + `DescribeInstanceTypes`, arch), images (+`Architecture`), status mapper | design §3.8, §3.10 | `AliyunModelMapperTest` (status table, arch, name fallback); live smoke: `verify` returns the caller identity ARN; specs per zone |
| M5.3 | Network & key pair | VPC/vSwitch list/create/delete, idempotent `ensureSecurityGroup`, `ensureSshKeyPair` (`DescribeKeyPairs`/`ImportKeyPair`, versioned name), user-data Base64 | design §3.14, §3.17 | `AliyunCloudProviderTest` (mocked SDK clients); live smoke: key pair `cachecloud-web` imported once, SG rules present |
| M5.4 | VM lifecycle | `runInstances` (`ClientToken`, `KeyPairName`, `UserData`, disks, `Amount`), list/get, start/stop (`StoppedMode=StopCharging`)/reboot, `DeleteInstance(Terminate=true)`; poller against real latency | design §3.8, §3.10, §3.18 | `AliyunCloudProviderTest` request construction; **real-account smoke**: AK/SK and `ram_role_arn` (`baseSource=STORED`) credentials → create 1 VM → `SUCCESS` after probe → SSH as `cachecloud-open` (RSA key) → stop → start → delete |
| M5.5 | Alibaba-specific behaviours | `RunInstances` explicit-credential rule (bound key pair, else discarded random `Password`), `Starting` status confirmation, throttling codes | design §3.17, §3.10, §9 | recorded in the provider README after the smoke test |
| M5.6 | Documentation | `provider/aliyun/package-readme.md`, trust-policy template content for RAM, open questions closed (plan §16 #6 `baseSource=RUNTIME`) | — | review |

**Exit checklist**: ☐ real-account smoke passes for AK/SK and `ram_role_arn` ☐ SSH with CacheCloud's RSA key works on a fresh ECS instance ☐ local loop still green ☐ CI green.

---

## 8. M6 — AWS provider and production readiness

**Goal**: the second cloud, plus everything needed to run the co-located production deployment safely.

| ID | Task | Deliverables | Design refs | Verification |
|---|---|---|---|---|
| M6.1 | SDK integration & client factory | AWS BOM (`ec2`, `sts`, `url-connection-client`), `AwsClientFactory` (`StaticCredentialsProvider` / `AwsSessionCredentials` / `StsAssumeRoleCredentialsProvider` / `DefaultCredentialsProvider`, per-region `Ec2Client`, `StsClient` in `aws.sts-region`, close on evict) | design §3.9, §3.10 | `AwsClientFactoryTest`; dependency tree recorded |
| M6.2 | Identity & metadata | `getCallerIdentity`, regions/zones, `describeInstanceTypeOfferings` + `describeInstanceTypes` (arch), images, status mapper (`pending` ambiguity) | design §3.9, §3.10 | `AwsModelMapperTest`; live smoke |
| M6.3 | Network & key pair | VPC/subnet, `ensureSecurityGroup`, `ensureSshKeyPair` (`describeKeyPairs`/`importKeyPair`), user-data | design §3.14, §3.17 | `AwsCloudProviderTest`; live smoke |
| M6.4 | VM lifecycle | `runInstances` (`ClientToken`, `KeyName`, tags, block devices, `NetworkInterfaces` when `assignPublicIp`), start/stop/reboot/`terminateInstances` | design §3.9, §3.10 | **real-account smoke**: `RUNTIME_IDENTITY`, cross-account `ASSUME_ROLE` with `baseSource=RUNTIME` + `externalId` (second test account via `assume-role-template`), `STS_TOKEN` minted with `aws sts get-session-token` works then `CREDENTIAL_EXPIRED`; create → SSH → delete |
| M6.5 | Production profile & hardening | `application-online.yml` (`server.address=127.0.0.1`, `enforce-mode=strict`, docker off), systemd units, home-network self-check against real instance metadata, `logback` masking, secrets scan in review checklist, rate-limit back-off | design §2.2, §3.16, §10, §12.1, §12.4 | `online` profile refuses docker mode and a mismatching home network; runbook executed on a staging host |
| M6.6 | Full regression & security review | `local-loop.sh` green; real-account smokes green; final code review walks `roles-and-handoffs.md` §4 (incl. security checklist); penetration-style checks on HMAC replay, masked VOs, no secrets in logs | design §14; integration §12.3 | review sign-off recorded |
| M6.7 | Documentation complete | module README (build/run/config/API), all package readmes, `AGENTS.md`, plan status, design docs synchronized | — | docs reviewed against code |

**Exit checklist**: ☐ AWS real-account smoke incl. cross-account assume role ☐ production runbook executed on staging ☐ security review sign-off ☐ docs complete.

---

## 9. M7 — Optional / future (not scheduled)
UI tab "云主机" (integration §13), reconciliation job, adopt-and-register in one call, token-broker integration for `STS_TOKEN`, Redis pre-install after registration, SSH key rollout task, cleanup job for operation/audit history.

---

## 10. Mapping to the plan's work packages and to the agent workflow

| Plan work package (§17) | Milestone | Notes |
|---|---|---|
| Phase 0 Scaffold · Phase 1 Foundation | M0 | unchanged |
| Phase 2 SPI & mock · Phase 2b Docker provider | M1 | docker before any cloud |
| Phase 3 Credentials & metadata | M1 (minimal: `RUNTIME_IDENTITY`, `AK_SK`, seed, metadata) · M4 (rest) | split so the local loop is not blocked by STS/assume-role work |
| Phase 5 Operations | M2 (engine, poller, short poll) · M4 (long polling) | |
| Phase 8 VM service | M2 (minimal create/power/delete/guards) · M4 (launch rules, estimate, network guard) | |
| Phase 10 cachecloud-web integration | M3 | now before the clouds |
| Phase 4 Network | M4 | |
| Phase 9 Hardening & docs | M4 (error mapping) · M6 (rest) | |
| Phase 6 Alibaba Cloud | M5 | |
| Phase 7 AWS | M6 | |

**How a milestone is executed (AI-agent workflow, `docs/ai-workflow/`)**: every task above is one *feature* (`feature-workflow.md`): a slug (e.g. `m1-5-docker-provider`), a brief/spec derived from the design section listed in the task, task cards written TDD-first, Agent 1 implements, Agent 2 reviews (spec, then quality), a verifier runs the task's *Verification* column. A milestone exits when its exit checklist is evidenced in `docs/work/<milestone>/verification-log.md` and the demo (the `local-loop.sh` output for M2–M4, the integration §12.1 checklist for M3) has been shown to the maintainer. Autonomy: M0–M1 can run at L1; M2–M3 at L1 with the milestone demo gated by a human; M4+ L0/L1 depending on security relevance (`constitution.md`).
