# CacheCloud ↔ Cloud Provider Adaptor — Integration Detailed Design (详细设计)

| | |
|---|---|
| Version | 1.0 (reorganized) |
| Date | 2026-12-01 |
| Status | Not implemented — design for review |
| Companion documents | Implementation plan: `docs/plans/2026-12-01-cloud-provider-adaptor-plan.md` · Adaptor detailed design: `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` (cited as "adaptor design §…") · Agent workflows: `docs/ai-workflow/` |
| Conventions | Prose in English; **code comments and user-facing messages in Chinese** (repo convention, `AGENTS.md`). `path:line` references point at the current `main` branch of `cachecloud-web`. |

**Contents**

1. Introduction · 2. Current state of the CacheCloud host pool · 3. Integration architecture (3.1 components & channels · 3.2 ownership & join keys · 3.3 configuration consistency · 3.4 design decisions · 3.5 deployment topology & the same-VPC rule) · 4. New components in `cachecloud-web` · 5. Data mapping · 6. Flows · 7. Network & security · 8. Endpoints · 9. Impact on existing features · 10. Failure handling & compensation · 11. Configuration · 12. Verification plan · 13. Future extensions

---

## 1. Introduction

### 1.1 Purpose
This document describes **how the existing CacheCloud project (`cachecloud-web`) works together with the new sub-project `cloud-provider-adaptor`**: who owns what, which calls go where, how a freshly created cloud VM becomes a Redis host in the existing host pool, how it is removed again, and what changes inside `cachecloud-web`.

### 1.2 How they work together — the short answer

| Aspect | Design |
|---|---|
| Processes & data | **Two separate processes with separate databases.** `cachecloud-web` keeps owning `cachecloud_open` (`machine_info`, `machine_room`, `instance_info`, …); the adaptor owns `cloud_provider_adaptor` and is the only component that talks to Alibaba Cloud / AWS. |
| Placement | **Co-located on one VM** in production (the "CacheCloud ops host"), talking over loopback — one network location, which makes "same VPC" a checkable property: in `online` mode the adaptor refuses (`409 VPC_MISMATCH`) to create a VM outside the ops host's VPC/region (or an explicitly peered one) *before* any cloud call (§3.5). |
| Communication | **One-directional HTTP + JSON from `cachecloud-web` to the adaptor**, every request signed with HMAC-SHA256. The adaptor never calls back; long-running cloud actions are *operations* that `cachecloud-web` long-polls (§3.4). |
| Join key | The VM's **private IP**: `cloud_vm.private_ip` ⇄ `machine_info.ip`. The adaptor keeps a `host_pool_status` (`NOT_REGISTERED / REGISTERED / REMOVED`) written back by `cachecloud-web`, so it can refuse to delete a VM still in the pool. |
| Code in `cachecloud-web` | A thin client (`CloudProviderAdaptorClient`), a service (`CloudVmService`) that maps a cloud VM to `machine_room` + `MachineInfo` through the **existing** `MachineDeployCenter`, two resumable **task-flow jobs** (`CloudVmProvisionTask`, `CloudVmReleaseTask`) on the existing `task_queue`/`BaseTask` framework, and a JSON controller (`/manage/cloudVm/*`) behind the existing admin login. Nothing about how CacheCloud uses a host after registration changes. |

### 1.3 Scope
In scope: the components above with their flows, data mapping, configuration, network rules, failure handling and verification. Out of scope: a UI page (future), automatic reconciliation jobs (future), callbacks/webhooks, and everything inside the adaptor (see its own design).

### 1.4 Change footprint in `cachecloud-web`
Measured against the module (571 Java files, ≈ 85 kLOC, 36 controllers): **≈ 1.2–1.5 kLOC in ~15 new files and < 40 changed lines across ~6 existing files**; no new Maven dependency, no schema change, no template in v1.

| New (phase 10) | ~LOC | | Existing, touched | Change |
|---|---|---|---|---|
| `CloudAdaptorConfig` + `CloudAdaptorProperties` | 40 | | `spring/spring-mvc.xml` | 2 lines: interceptor mapping `/manage/cloudVm/*`, `/manage/cloudVm/**` |
| `HmacSigner` (copy of the adaptor's) | 70 | | `TaskService` / `TaskServiceImpl` | 2 factory methods |
| `CloudProviderAdaptorClient` + VOs | 350–400 | | `TaskConstants` | param keys, 2 timeouts |
| `CloudVmService` (+impl) | 300–400 | | `application-{profile}.yml` | one `cachecloud.cloud.adaptor` block |
| `CloudVmProvisionTask`, `CloudVmReleaseTask` | 200–250 | | `MachineManageController.doDelete` | **optional** 1-call hook (write-back `REMOVED`) |
| `CloudVmManageController`, `CloudAdaptorException` | 150 | | package readmes, `AGENTS.md` | docs |

---

## 2. Current state — what a CacheCloud host is and how it is used

### 2.1 Host lifecycle today (all manual)
1. An operator prepares a machine (runs `redis-ecs/script/cachecloud-init.sh` by hand: user/group 400, `/opt/cachecloud/*`, `/data/redis`, sysctl settings) and opens SSH for CacheCloud.
2. The operator adds the host in the UI (`templates/manage/machine/addMachine.html`) → `MachineManageController.doAdd` (`web/controller/MachineManageController.java:181`) builds a `MachineInfo` (ip, room name, mem GB, cpu, disk, virtual, realIp, type, useType, disType, rack, `sshUser/sshPasswd = ConstUtils.USERNAME/PASSWORD`, `available=1`) and calls `MachineDeployCenter.addMachine` → `machineDao.saveMachineInfo`, an **upsert on `ip`** (`resources/mapper/MachineDao.xml:158`).
3. "Deleting" a host (`doDelete`, `:247`) calls `MachineDeployCenter.removeMachine`, which only sets `machine_info.available = 0` and deletes statistics rows (`MachineDao.xml:171`); the machine itself is never touched.
4. Rooms (`machine_room`) are maintained by hand in the same page; `machine_info.room` stores the `machine_room.name` string (`addMachine.html:48`), there is no unique key on `name`, and `MachineRoomDao.getEffectiveRoom()` lists the valid ones.

### 2.2 How a host is used after it is in `machine_info` (unchanged by this design)

| Use | Where | Consequence for a cloud VM |
|---|---|---|
| Becomes a deployment candidate | `MachineDao.xml:204` `getMachineInfoAndUsedInfo`: `available = 1` + optional `room/type/use_type/dis_type`; `AppServiceImpl.getMachineCandiList` (`:888`) computes free memory from `machine_info.mem` and free CPU from `machine_info.cpu − instanceNum` | `mem` and `cpu` **must be filled from the cloud instance spec** |
| Per-minute machine collection | `schedule/brevity` registers `MACHINE_INFO` / `MACHINE_MONITOR` / `MACHINE_NMON` tasks for every machine | starts ~1 min after registration; **requires working SSH** |
| Redis installation at deploy time | `RedisServerInstallTask.pushConfig` → `RedisConfigTemplateServiceImpl.checkAndInstallRedisResource` (`:495`) → `installRedisOnMachine` (`:552`): `cd /opt/cachecloud && wget <repo-url> && tar -xvf …` **on the host** | the VM needs `wget`, `tar`, write access to `/opt/cachecloud` for the SSH user, and HTTP(S) access to the Redis resource repository (`system_resource`) |
| Remote commands / stats | `SSHUtil` / `SSHTemplate` (Apache MINA sshd 2.9.2): port `ConstUtils.SSH_PORT_DEFAULT` (22), user `ConstUtils.USERNAME`, auth `ConstUtils.SSH_AUTH_TYPE` (1 password / 2 public key), key file `ConstUtils.PUBLIC_KEY_PEM` (`/opt/ssh/id_rsa`, RSA/ECDSA only — no ed25519); `getMachineInfo` parses `top`, `/proc/meminfo`, `mount`, `df` | the VM must allow SSH **with that global identity**; standard Linux userland tools must exist |
| Client access to Redis | CacheCloud and applications connect to Redis ports on the host | the security group must allow 6379+ (server), 26379+ (sentinel), cluster bus ports, from the ops host and the applications' CIDRs |

### 2.3 Checklist a cloud VM must satisfy to be a CacheCloud host

| # | Requirement | Provided by |
|---|---|---|
| 1 | Private IPv4 reachable from the ops host | home VPC / subnet enforced by the adaptor (§3.5) |
| 2 | SSH on port 22 as `cachecloud.machine.ssh.name`, with the global password or the public half of CacheCloud's key in `authorized_keys` | adaptor bootstrap — cloud-init user-data + imported key pair (adaptor design §3.17); must match §3.3 |
| 3 | Security group: 22 from the ops host; Redis ports from the ops host and app CIDRs; intra-subnet all | adaptor `ensureSecurityGroup` (§7.2) |
| 4 | `wget`, `tar`, `sh`, `ps`, `top`, `df`, `mount`, `mkdir`, `chown`; `/opt/cachecloud/{conf,data,logs}`, `/tmp/cachecloud`, `/data/redis` owned by the SSH user | standard Linux images + user-data `runcmd` |
| 5 | `vm.overcommit_memory=1`, THP disabled | user-data `runcmd` (not in docker dev mode) |
| 6 | Network path from the VM to the Redis resource repository | deployment-specific; verify once per region (locally: `cpa-dev-repo`, §12.1) |
| 7 | Correct `mem` / `cpu` / `disk` in `machine_info` | `CloudVmService` from `cloud_vm` (§5.1) |
| 8 | A room to belong to | `CloudVmService.ensureRoom` (§5.2) |

---

## 3. Integration architecture

### 3.1 Components and channels

```mermaid
flowchart LR
  subgraph CCW["cachecloud-web (:8080) — existing process"]
    UI["operator (browser / curl)"]
    CTL["CloudVmManageController\n/manage/cloudVm/* (new)"]
    SVC["CloudVmService (new)\nroom + MachineInfo mapping"]
    CLI["CloudProviderAdaptorClient (new)\nRestTemplate + HMAC"]
    T1["CloudVmProvisionTask (new)\ntask_queue / BaseTask"]
    T2["CloudVmReleaseTask (new)"]
    MDC["MachineDeployCenter\nMachineRoomDao (existing)"]
    JOBS["brevity collection, deploy tasks,\nSSH (existing, unchanged)"]
    DB1[("cachecloud_open\nmachine_info, machine_room, task_queue…")]
  end
  subgraph CPA["cloud-provider-adaptor (:8081) — new process, same VM"]
    API["/v1/** REST (HMAC)"]
    DB2[("cloud_provider_adaptor\ncloud_credential, cloud_vm,\ncloud_operation…")]
  end
  CLOUD["Alibaba Cloud / AWS"]
  VMs["cloud VMs (Redis hosts) in the home VPC"]

  UI --> CTL --> SVC
  SVC --> CLI
  SVC --> T1 & T2
  T1 & T2 --> SVC
  SVC --> MDC --> DB1
  JOBS --> DB1
  CLI -- "HTTP+JSON, HMAC-SHA256 over loopback" --> API
  API --> DB2
  API --> CLOUD --> VMs
  JOBS -- "SSH :22 / Redis ports" --> VMs
```

| Channel | Direction | Protocol | Purpose |
|---|---|---|---|
| `CloudProviderAdaptorClient` → `/v1/**` | cachecloud-web → adaptor | HTTP + JSON + HMAC over **loopback** (`http://127.0.0.1:8081`, same VM) | all cloud operations |
| `CloudVmService` → `MachineDeployCenter` / `MachineRoomDao` | in-process | Java (existing APIs) | host-pool registration / removal, rooms |
| `CloudVmProvisionTask` / `CloudVmReleaseTask` | in-process | task framework (`task_queue`, Quartz `TaskExecuteJob` every 10 s) | long-running, resumable orchestration |
| cachecloud-web → VM | network | SSH 22, Redis ports | everything CacheCloud already does with a host — only inside the **home VPC** (or peered VPCs) |
| adaptor → VM | network | TCP 22 probe (same host ⇒ same reachability as cachecloud-web) | readiness check before `SUCCESS` |
| adaptor → clouds | network | HTTPS 443 | official SDKs |

### 3.2 Ownership and join keys

| Data | Owner | Readers | Notes |
|---|---|---|---|
| `cachecloud_open.machine_info` / `machine_room` | `cachecloud-web` | cachecloud-web only | the adaptor never reads or writes them; `machine_info.ip` is the join key |
| `cloud_provider_adaptor.*` | adaptor | adaptor only | `cachecloud-web` sees projections through the API |
| `cloud_vm.private_ip` | adaptor (from the cloud) | both | copied into `machine_info.ip` at registration |
| `cloud_vm.host_pool_status` | written by cachecloud-web, stored by the adaptor | both | `REGISTERED` blocks `DELETE_VM` without `force` |
| SSH identity | `cachecloud-web` (`system_config`) | both | mirrored into the adaptor's bootstrap config (§3.3) and **verified at registration by a real SSH login from cachecloud-web** |

### 3.3 Configuration consistency between the two systems

| `cachecloud-web` (`system_config`, loaded into `ConstUtils` by `ConfigServiceImpl:67`) | adaptor (`cpa.bootstrap.*`, adaptor design §3.17) | Must satisfy |
|---|---|---|
| `cachecloud.machine.ssh.name` (`ConstUtils.USERNAME`, default `cachecloud-open`) | `ssh-user` | identical user name (the SSH login name is always this value; `cachecloud.public.user.name` is unused by the SSH code) |
| `cachecloud.machine.ssh.password` | `ssh-password` | identical (password mode) |
| `cachecloud.ssh.auth.type` = 1 (password) | `ssh-mode=password` | same mode |
| `cachecloud.ssh.auth.type` = 2 (public key), key file `cachecloud.public.key.pem` (`/opt/ssh/id_rsa`, RSA) | `ssh-mode=keypair`, `ssh-public-key` = `id_rsa.pub`, `key-pair-name=cachecloud-web` | the user-data installs exactly the key CacheCloud signs with; the adaptor also imports it as the provider key pair of each region and binds it at launch — `cachecloud-web` keeps using `/opt/ssh/id_rsa`, nothing in its SSH layer changes |
| — | key pairs *created* by the cloud (`createKeyPair`) | **not used**: the adaptor only imports public keys; a cloud-minted pair would come with a private key CacheCloud has no per-host storage for |
| `cachecloud.machine.ssh.port` (22) | SG rule tcp/22 from `allow-ssh-cidrs` | the SSH pool's port is fixed; SGs must use 22 |
| private IP of the ops host | `cpa.network.home.private-ip` → defaults of `allow-ssh-cidrs`, `allow-redis-cidrs` | the SG the adaptor creates admits the ops host |
| `cachecloud.cloud.adaptor.*` (§11) | `cpa.security.clients[]`, `cpa.network.home.vpc-id` | same `access-key`/`secret-key`; same home VPC id |

A mismatch is caught at registration: `registerToHostPool` performs a real SSH login (`ls / | wc -l`, as `BaseTask.checkMachineIsConnect` does) before calling `addMachine`, so a VM is never added to the pool if CacheCloud cannot manage it.

### 3.4 Design decisions

| Decision | Choice | Alternatives considered |
|---|---|---|
| Orchestration of "provision → wait → check SSH → register" | **task-flow jobs** on the existing `task_queue` + `BaseTask` framework | synchronous controller call (a 2–10 min request that dies with the node); in-JVM `@Async` (invisible, not resumable); a Quartz trigger (static XML, overkill). The task framework gives persisted step status (`task_step_flow`), step logs in the UI (`/manage/task/flow`) and **resume from the failed step** on re-run |
| Registration trigger | explicit — the provision task registers at its last step; a `register` endpoint exists for VMs adopted later | automatic registration of every new VM — unsafe while bootstrap config may still be wrong |
| Waiting for cloud operations | long polling `GET /v1/operations/{id}?waitSeconds=30` inside the task (adaptor design §3.18) | webhooks (the adaptor would have to authenticate against cachecloud-web and reach it); SSE/WebSocket (persistent channels do not fit the request/response HMAC model); 10 s short polling (works, 3× the requests) |
| Host-pool state | write-back `host_pool_status` to the adaptor | joining on every list call — costs a lookup per VM and cannot guard deletes |
| Room granularity | one `machine_room` per **zone** (`roomLevel=zone`), configurable per region | a flat "cloud" room — loses the `room` filter app deployment uses (`MachineDao.xml:222`) |
| Deleting cloud VMs from the old machine page | unchanged in v1 + optional consistency hook in `doDelete` (§9) | blocking the old delete for cloud VMs — special-casing the legacy page |
| Local development | the adaptor's **docker mode** (adaptor design §3.12): containers on `cpa-devnet` act as VMs, so every cachecloud-web step — SSH check, registration, collection, Redis install via `wget`, release — runs for real without cloud credentials; cachecloud-web needs no dev-only code path | registering the developer's laptop as a host (cannot be released/recreated; hides bootstrap mismatches); the in-memory mock alone (cannot prove SSH/network/install) |
| Instance types & launch settings | the adaptor owns the catalog, rules (zone availability, vCPU floor, arch & optional family guard, prices — adaptor design §3.7) and **persisted per-role launch settings** (`cloud_launch_setting` via `/v1/launch-settings`, validated on save against the live catalog); `cachecloud-web` proxies `/manage/cloudVm/launchSettings` and keeps YAML **fallback preselections** per provider for zero-config startup | duplicating catalog or setting tables in `cachecloud-web` (would require `cachecloud_open` schema changes) |

### 3.5 Deployment topology and the same-VPC rule

**Topology.** `cachecloud-web` and `cloud-provider-adaptor` are installed on **one VM** (the "CacheCloud ops host") inside the VPC where Redis hosts are provisioned (the *home VPC*). The adaptor binds to loopback (`127.0.0.1:8081`, actuator `127.0.0.1:8889`); cachecloud-web keeps its admin ports (8080/8888) behind the existing LB/VPN. Two `systemd` units, start order adaptor → web, ≈ 512 MB heap for the adaptor (adaptor design §12.1).

```mermaid
flowchart LR
  OPS["operators"] -- ":8080" --> CW
  subgraph HOST["CacheCloud ops host — one VM in the home VPC"]
    CW["cachecloud-web :8080"]
    CA["cloud-provider-adaptor\n127.0.0.1:8081"]
    CW -- "HTTP+JSON+HMAC (loopback)" --> CA
  end
  CA -- "cloud APIs :443" --> CLOUD["Alibaba Cloud / AWS"]
  CW -- "SSH 22 / Redis ports" --> VMS["Redis VMs — home VPC only (strict)"]
  CA -- "SSH probe :22" --> VMS
```

**Why co-located.** One host means one network identity: if the adaptor can SSH-probe a VM, cachecloud-web can manage it; if a VPC is routable for one, it is for the other; the SG the adaptor creates needs exactly one IP (`home.private-ip/32`); and the HMAC channel never leaves the machine.

**Same-VPC rule (production = `online` profile).** The adaptor's `NetworkGuard` (adaptor design §3.16) holds the ops host's declared network identity (`cpa.network.home.*`, verified at startup against the cloud's instance metadata) and, with `enforce-mode=strict`, refuses every VM / estimate / subnet request whose `vpcId` is not the home VPC (or in `cpa.network.allowed-vpcs`) or whose `regionId` is not the home region, and refuses `POST /v1/vpcs` outright (production adopts the existing home VPC via `sync`). Nothing is created, nothing is billed, and the operator gets `409 VPC_MISMATCH` with both VPC ids in the message.

| Layer | Check | Outcome |
|---|---|---|
| cachecloud-web `CloudVmService.preview/provision` | `vpcId` ∈ {`home-vpc-id`} ∪ `allowed-vpc-ids` (when configured) | early refusal before any adaptor call, with a CacheCloud-style message |
| adaptor `NetworkGuard` (authority) | strict: `vpcId` = home ∨ allowed **and** `regionId` = home region | `409 VPC_MISMATCH`, no cloud call |
| adaptor startup | declared home vs. detected instance metadata | mismatch → refuses to start |
| `registerToHostPool` | real SSH login to the VM (unchanged) | last line of defence: a misconfigured peering still fails here instead of polluting `machine_info` |

**Peered VPCs** — only by explicit configuration on both sides (`cpa.network.allowed-vpcs` and `allowed-vpc-ids`); routing, SG rules for the ops host IP and Redis-client reachability remain the network team's responsibility.

**Local dev** — `enforce-mode=off`, the home is `vpc-local`/`cpa-devnet` by construction; the negative path is exercised by starting the adaptor with `--cpa.network.enforce-mode=strict --cpa.network.home.vpc-id=vpc-local --cpa.network.home.region-id=local` and requesting another `vpcId` (§12.1 step 9).

**Split deployment (exception).** If the adaptor must run elsewhere: declare `cpa.network.home.*` from **cachecloud-web's** host, bind the adaptor to an internal interface, allow 8081 from the cachecloud-web host only, disable the SSH probe when the adaptor has no route to the VPC.

---

## 4. New components in `cachecloud-web`

### 4.1 `configuration/CloudAdaptorConfig` + `CloudAdaptorProperties`
`@ConfigurationProperties(prefix = "cachecloud.cloud.adaptor")`: `baseUrl` (`http://127.0.0.1:8081`), `accessKey`, `secretKey`, `connectTimeoutMs` (3000), `readTimeoutMs` (45000 — above the long-poll wait), `roomLevel` (`zone` | `region`), `defaultUseType` (0), `homeVpcId` / `homeRegionId` / `allowedVpcIds` (caller-side mirror of the same-VPC rule), and **launch defaults per provider** (`defaults.<provider>.instanceType / imageId / zoneId / systemDiskGb / dataDiskGb` — preselections, never constraints; `preview` validates them against the adaptor's live catalog so a stale default is reported, never silently sent). Declares the `RestTemplate` bean `cloudAdaptorRestTemplate` (`HttpComponentsClientHttpRequestFactory`, Apache HttpClient 4.5.13 already on the classpath) with the `HmacRequestInterceptor` (signing `request.getURI().getRawPath()` — path without query string — to match the adaptor) and a no-throw `ResponseErrorHandler` so 4xx/5xx JSON envelopes are deserialized by the client instead of being swallowed by `HttpStatusCodeException`.

### 4.2 `web/util/HmacSigner`
Identical algorithm to the adaptor's `HmacSigner` (adaptor design §3.4, §5.2): `stringToSign = method\npath\ntimestamp\nnonce\nsha256hex(body)`, `signature = Base64(HMAC-SHA256(secret, stringToSign))`. A deliberate ~60-line duplication, documented in both package readmes, protected against drift by a shared test vector in the Javadoc.

### 4.3 `web/service/impl/CloudProviderAdaptorClient`
`@Component` wrapping `cloudAdaptorRestTemplate`. Every call goes through `exchange(method, path, body, ParameterizedTypeReference<CloudAdaptorResponse<T>>)`; the interceptor adds the four `X-CPA-*` headers; on non-2xx or `success=false`, the client reads the deserialized `CloudAdaptorResponse` envelope (falling back to raw body if non-JSON) and throws `CloudAdaptorException(httpStatus, code, message, data)` (`exception/CloudAdaptorException`) so codes like `VPC_MISMATCH` / `PROVIDER_ERROR` and validation problem lists are preserved. VO/DTO classes live in `web/vo/cloud/`; the adaptor's envelope is unwrapped by the client.

| Method | Adaptor endpoint | Returns |
|---|---|---|
| `listProviders()` | `GET /v1/providers` | `List<CloudProviderVO>` |
| `listCredentials(…)`, `getCredential(id)` | `GET /v1/credentials…` | `PageResult<CloudCredentialVO>` / `CloudCredentialVO` (masked) |
| `listRegions`, `listZones`, `listInstanceSpecs`, `listImages` | metadata endpoints | lists of VOs (specs carry `eligible`, `ineligibleReason`, prices) |
| `getLaunchSettings`, `saveLaunchSettings` | `GET /v1/launch-settings`, `PUT /v1/launch-settings` | `LaunchSettingsBundleVO` / `LaunchSettingVO` (validated on save by the adaptor) |
| `listVpcs`, `listSubnets` | `/v1/vpcs`, `/v1/subnets` | pages |
| `estimate(CreateCloudVmRequest)` | `POST /v1/vms/estimate` | `ProvisionPreview` parts: spec, zone assignments, `projectedMonthlyCost` |
| `createVm(CreateCloudVmRequest)` | `POST /v1/vms` | `CreateVmResult{operationId, vmIds}` (`@JsonProperty("id")` on `operationId`, matching the adaptor's `Operation` payload) |
| `listVms`, `getVm(id, refresh)`, `getVmByIp`, `syncVms` | `/v1/vms…` | page / `CloudVmVO` / `SyncResultVO` |
| `startVm`, `stopVm`, `rebootVm`, `deleteVm` | `POST /v1/vms/{id}/…` | `CloudOperationVO` |
| `getOperation(id)`, `getOperation(id, waitSeconds)`, `waitOperations(ids, waitSeconds, waitFor)` | `GET /v1/operations…` | `CloudOperationVO` / `List<CloudOperationVO>` |
| `updateHostPool(id, status)` | `PUT /v1/vms/{id}/host-pool` | `CloudVmVO` |

### 4.4 `web/service/CloudVmService` (+ `impl/CloudVmServiceImpl`)

| Method | Responsibility |
|---|---|
| `ProvisionPreview preview(CreateCloudVmRequest)` | **same-VPC pre-check** (§3.5) → fill missing `instanceType` / `imageId` / `zoneId` / disk sizes from the adaptor's saved `launch-settings` (per role scope `DATA`/`SENTINEL`/`DEFAULT`, falling back to `defaults.<provider>` YAML) → `POST /v1/vms/estimate` (the adaptor is the authority: zone availability, vCPU floor, arch & family guard, per-zone subnet & `zonePlan` anti-affinity, image by id or name, disk bounds — **all** problems at once) → resolved spec, per-slot `zoneAssignments` (with `placementRole`), `projectedMonthlyCost` (null = unknown) |
| `LaunchSettingsBundleVO getLaunchSettings(credentialId, regionId, roleScope)` / `LaunchSettingVO saveLaunchSettings(req)` | thin proxy to adaptor `GET/PUT /v1/launch-settings` (runtime-editable instance type / image / zone / disk defaults per role without restarting `cachecloud-web`) |
| `CreateVmResult provision(CreateCloudVmRequest)` | `preview` + `client.createVm` (forwards `zonePlan` / `placementRole` / `affinityGroup`); the adaptor re-validates authoritatively at create |
| `CloudDeployPlanVO planDeploy(CloudDeployPlanRequest)` | **zone-labeled primary/replica/sentinel host placement** (§5.4): selects registered `machine_info` hosts matching `zonePlan` (`rack == zoneId`, `extra_desc` `role=` affinity, cross-AZ primary/replica anti-affinity), outputs CacheCloud `List<DeployInfo>` + any per-`(zoneId, role)` capacity `shortfalls[]` |
| `List<CloudVmRowVO> listVms(query)` | `client.listVms` (supports `zoneId`, `placementRole` filters + optional `syncVms`) joined with `machine_info` by private IP (`machineCenter.getMachineInfoByIp`, `getMachineInstanceCountMap`) → `registered`, `machineId`, `available`, `instanceCount` |
| `CloudVmVO registerToHostPool(vmId, useType)` | idempotent; algorithm below |
| `void unregisterFromHostPool(vmId)` | algorithm below |
| `submitProvisionTask(req, user)` / `submitReleaseTask(vmIds, force, user)` | `taskService.addCloudVmProvisionTask` / `addCloudVmReleaseTask` → `taskId` |
| `MachineRoom ensureRoom(vm, subnet)` | find by exact name among `machineRoomDao.getEffectiveRoom()`, else `machineDeployCenter.addMachineRoom` |
| `MachineInfo toMachineInfo(vm, roomName, useType)` | mapping in §5.1 |
| `void notifyMachineRemoved(ip)` | optional hook (§9): `getVmByIp` → if `REGISTERED` → write-back `REMOVED`; never throws |

**`registerToHostPool(vmId, useType)`**
```
1. vm = client.getVm(vmId, refresh=true)                      // live status
   require vm.status == RUNNING && vm.privateIp != null        → else CONFLICT "虚机未就绪"
2. existing = machineCenter.getMachineInfoByIp(vm.privateIp)
   if existing is online && !extraDesc.contains("vmId=" + vmId) → CONFLICT "IP已被其他机器占用"
3. SSH login `ls / | wc -l` as the global identity (3 attempts, 5 s apart)
   → fail: CONFLICT "SSH登录失败, 请检查cachecloud机器ssh配置与adaptor bootstrap配置是否一致"
4. room  = ensureRoom(vm)                                       // name per roomLevel (§5.2)
5. machineDeployCenter.addMachine(toMachineInfo(vm, room.name, useType))   // upsert on ip; re-enables an offline row
6. client.updateHostPool(vmId, REGISTERED)
```
Host-pool first (5 before 6): if the write-back fails the VM is already usable; the list view reconciles the flag by IP join and `register` can be re-run.

**`unregisterFromHostPool(vmId)`**
```
1. vm = client.getVm(vmId); info = machineCenter.getMachineInfoByIp(vm.privateIp); if null → already gone
2. instances = machineCenter.getMachineInstanceInfo(vm.privateIp)
   if non-empty → CONFLICT "机器下仍有实例, 请先下线实例"        // never bypassed, not even with force
3. machineDeployCenter.removeMachine(info)                      // available = 0
4. client.updateHostPool(vmId, REMOVED)                          // best effort, logged on failure
```

### 4.5 Task jobs — `task/tasks/cloud/`
Both extend `BaseTask`, are `@Component("<Name>") @Scope("prototype")`, use `app_id = -1` like the other machine-level tasks, keep all cross-step state in `paramMap` (re-serialised into `task_queue.param` after every step), and `@Autowired` `CloudVmService` themselves.

**`CloudVmProvisionTask`**

| Step | What it does | Result |
|---|---|---|
| `init` | reads the request fields and the resume keys `operationId`, `vmIds`, `registeredIps` | `SUCCESS` |
| `submitProvision` | if `operationId == null`: `cloudVmService.provision(req)` → store `operationId`, `vmIds`; exceptions logged with `marker` | `SUCCESS` / `ABORT` |
| `waitOperation` | `getOperation(operationId, waitSeconds=30)` (long poll) until `SUCCESS` / `FAILED` (`ABORT` with `errorMessage`) / `TaskConstants.CLOUD_VM_PROVISION_TIMEOUT` (1800 s) | |
| `checkSsh` | per vmId: `RUNNING` with `privateIp`; `checkMachineIsConnect(ip)` up to 10 attempts, 10 s apart | `ABORT` names the IP and points at §3.3 |
| `registerMachine` | per vmId not yet in `registeredIps`: `registerToHostPool(vmId, useType)`; append the ip | `ABORT` on the first failure |
| `showResult` | logs `ip → room (mem/cpu/disk)` per VM; reminds that Redis is installed at first deployment | `SUCCESS` |

**`CloudVmReleaseTask`**

| Step | What it does |
|---|---|
| `init` | `vmIds`, `force`; resume keys `unregistered`, `operationIds` |
| `checkNoInstances` | per VM: if `machine_info` has the IP and `getMachineInstanceInfo(ip)` is non-empty → `ABORT` (instances must be offlined first) |
| `unregisterMachine` | per vmId not in `unregistered`: `unregisterFromHostPool(vmId)` (idempotent) |
| `deleteVm` | if no `operationIds` yet: one `client.deleteVm(vmId, force)` per VM |
| `waitOperation` | `client.waitOperations(ids, waitSeconds=30, waitFor=all)`; all `SUCCESS` → `SUCCESS`; any `FAILED` → `ABORT` with the provider message (machine already offline; a re-run retries the delete only) |
| `showResult` | summary |

`TaskService` / `TaskServiceImpl` gain `addCloudVmProvisionTask(req, parentTaskId)` and `addCloudVmReleaseTask(vmIds, force, parentTaskId)` (`generateAndSaveTaskQueue(-1, className, JSON, importantInfo, parentTaskId)`); `TaskConstants` gains the param keys and the two timeouts.

> Framework caveat (`task/package-readme.md`, note 5): the "already running" guard in `executeTask` is commented out, so a Quartz pickup and a manual `/manage/task/execute` can run the same task concurrently. The jobs tolerate it (resume keys, idempotent registration), but operators must not click *retry* while the status is `RUNNING`.

### 4.6 `web/controller/CloudVmManageController`
`@Controller @RequestMapping("manage/cloudVm")`, extends `BaseController`, JSON through `GeneralResponse<T>` (`web/vo/GeneralResponse`) written with `sendMessage`. Endpoints in §8. Protected by the existing `ManageUserLoginInterceptor` once `/manage/cloudVm/*` and `/manage/cloudVm/**` are added to `spring/spring-mvc.xml` (§9).

---

## 5. Data mapping

### 5.1 `cloud_vm` → `machine_info`

| `MachineInfo` field | Source | Notes |
|---|---|---|
| `ip` | `vm.privateIp` | join key; `machine_info.ip` is `varchar(16)` → IPv4 only |
| `room` | `ensureRoom(vm).getName()` | room **name**, like the manual UI |
| `mem` / `cpu` / `disk` | `vm.memoryGb` / `vm.cpu` / `vm.diskGb` | used for deployment capacity planning |
| `virtual` / `realIp` | `1` / `""` | a VM; the cloud hides the hypervisor |
| `type` | `MachineInfoEnum.TypeEnum.REDIS_NODE` (0) | Redis host |
| `useType` | request (`defaultUseType` = 0) | 0 专用 / 1 测试 / 2 混合 / 3 sentinel |
| `disType` | `osType`: centos → 0, ubuntu → 1, others → 0 | |
| `k8sType` / `rack` / `groupId` | `0` / `zoneId` (canonical AZ label used by §5.4 placement) / `vm.id` narrowed to `int` (`<= Integer.MAX_VALUE`, else `0`; `machine_info.groupId` is `int(11)`, informational marker; nothing reads `groupId` for machines) | |
| `extraDesc` | `cloud-provider-adaptor vmId=<id> provider=<code> region=<r> zone=<z> role=<PRIMARY\|REPLICA\|SENTINEL\|ANY> instanceId=<i>` | how `registerToHostPool` recognises its own row and §5.4 reads the VM's placement role without a schema change |
| `sshUser` / `sshPasswd` | `ConstUtils.USERNAME` / `ConstUtils.PASSWORD` | identical to `MachineManageController.doAdd` |
| `serviceTime` / `modifyTime` / `faultCount` / `warn` / `collect` / `available` | now / now / 0 / 1 / 1 / `AvailableEnum.YES` | identical to `doAdd` |
| `versionInstall` | `null` | filled after the first deployment |

### 5.2 Region / zone → `machine_room`

> Schema limits (`cachecloud-web/sql/3.3.sql:1191`, `:1244`): `machine_info.room` is **`varchar(20)`** and `machine_room.ip_network` is **`varchar(32)`** (even though `machine_room.name` is `varchar(255)`). Room names must therefore stay **≤ 20 characters** so `machine_info` inserts never fail in MySQL 8 strict mode; the full human-readable name goes into `machine_room.desc`.

| `MachineRoom` field | `roomLevel=zone` (default) | `roomLevel=region` |
|---|---|---|
| `name` (≤ 20 chars) | `zoneId` for clouds (e.g. `cn-hangzhou-i`, `us-east-1a`), `docker-devnet-1` locally; truncated to 20 chars if a zone id ever exceeds 20 | `regionId` (e.g. `cn-hangzhou`, `us-east-1`, locally `docker-local`), ≤ 20 chars |
| `status` / `desc` | `1` / `auto-created by cloud-provider-adaptor (<provider> <regionName> <zoneId>)` | `1` / `auto-created by cloud-provider-adaptor (<provider> <regionName>)` |
| `ipNetwork` (≤ 32 chars) | subnet CIDR (e.g. `172.28.0.0/24`) | primary VPC CIDR (truncated to 32 chars) |
| `operator` | `阿里云` / `AWS` / `本地Docker` | |

`machine_room.name` has no unique key, so `ensureRoom` matches by exact name among `getEffectiveRoom()`; two concurrent tasks can at worst create a duplicate row — harmless, and the manual UI has the same property.

### 5.3 `host_pool_status`
`NOT_REGISTERED` → (`registerToHostPool` → `REGISTERED`) → (`unregisterFromHostPool`, the release task, or the optional `doDelete` hook → `REMOVED`), and `REMOVED → REGISTERED` on re-registration. The adaptor refuses `DELETE_VM` on a `REGISTERED` VM without `force`, which is why the release task always unregisters before deleting.

### 5.4 Zone placement & primary/replica VM affinity
Ported from `~/ws/cloud-redis-manager` (`docs/design/08-redis-create.md` §3, `center/lib/redis/{placement,nodes,service,cluster}.ts`) and adapted to CacheCloud's existing `machine_info` schema with zero DDL changes.

**Why this is needed in CacheCloud.** Today `AppServiceImpl.generateDeployInfo` (`web/service/impl/AppServiceImpl.java:743-881`) filters hosts by a single `room` and only guards against master/slave co-location via `isSameRealMachine` (`:1215`, which for `virtual=1` compares `extraDesc.equals(realIp)` — always false when `realIp=""`, so it only avoids identical IPs and is completely blind to cloud availability zones). For HA Redis on cloud VMs, primaries and replicas must land on **zone-labeled VMs in distinct availability zones** (and optionally role-pinned VMs).

**How zone & role labels live in `machine_info` (no schema change)**
- `machine_info.rack` = `vm.zoneId` (e.g. `cn-hangzhou-i`, `us-east-1a`, locally `devnet-1` / `devnet-2`).
- `machine_info.room` = `vm.zoneId` under default `roomLevel=zone` (or `regionId` under `roomLevel=region`); because `MachineDao.xml:120,223` uses `instr(room, #{room}) > 0`, querying with the region prefix (e.g. `cn-hangzhou`) retrieves hosts across all zones of that region.
- `machine_info.extra_desc` carries `zone=<zoneId> role=<PRIMARY|REPLICA|SENTINEL|ANY>` written from `cloud_vm.zone_id` and `cloud_vm.placement_role` (which the adaptor also tags on the cloud VM as `cpa:zone`, `cpa:role`).

**Placement rules (`CloudVmService.planDeploy` / pure `CloudZonePlacementPlanner`)**

Input `CloudDeployPlanRequest`: `{ topology (STANDALONE|SENTINEL|CLUSTER), shards (1 for standalone/sentinel), replicasPerShard (0..2), primaryZoneId, replicaZoneIds[], sentinelZoneIds?, affinityMode (STRICT_ROLE_ZONE|PREFER_ZONE_SPREAD), memGbPerInstance, cpuPerInstance?, useType?, excludeIps? }`.

| Rule | Behavior |
|---|---|
| 1. Primary zone affinity | Every shard's **master** selects an eligible `machine_info` host (`available=1`, free memory & CPU per `getMachineCandiList` formula) with `rack == primaryZoneId` and role label `PRIMARY` (or `ANY` fallback when `affinityMode == PREFER_ZONE_SPREAD`; in `STRICT_ROLE_ZONE`, a host explicitly labeled `REPLICA` or `SENTINEL` is never assigned a master). |
| 2. Replica zone affinity & cross-AZ anti-affinity | Replica `r` of each shard (`0 .. replicasPerShard-1`) selects an eligible host with `rack == replicaZoneIds[r % len]` and role label `REPLICA` (or `ANY` fallback). Always enforces **`replica.ip != primary.ip`**; whenever `replicaZoneIds` differs from `primaryZoneId` (or in `STRICT_ROLE_ZONE`), enforces **`replica.rack != primary.rack`**. |
| 3. Sentinel spread | For `SENTINEL` topology, sentinel nodes spread round-robin across `sentinelZoneIds` (preferring `role=SENTINEL` / `use_type=3` hosts, distinct zones first) so quorum survives a single-AZ outage. |
| 4. Actionable shortfalls | When candidate hosts cannot satisfy a `(zoneId, role)` slot, `STRICT_ROLE_ZONE` does **not** silently co-locate master and replica in the same AZ — it returns `shortfalls: [{zoneId, placementRole, required, available, missing}]` plus a Chinese message (e.g. `"可用区 cn-hangzhou-j 缺少 REPLICA 角色云主机 (需要 2 台, 可用 0 台)"`) that maps directly to a `POST /manage/cloudVm/provision` request with matching `zonePlan`. `PREFER_ZONE_SPREAD` falls back to any eligible host in another zone (never same IP) and records `warnings[]`. |
| 5. Output | Standard CacheCloud `List<DeployInfo>` (master/slave/sentinel IP pairs) ready for the existing app deployment flow, leaving `AppServiceImpl.generateDeployInfo` unchanged for legacy non-cloud hosts. |

**End-to-end provisioning + placement loop**
1. Operator calls `POST /manage/cloudVm/provision` with `zonePlan: { primaryZoneId: "cn-hangzhou-i", primarySubnetId: "vsw-a", replicaZoneIds: ["cn-hangzhou-j"], replicaSubnetIds: ["vsw-b"], replicasPerPrimary: 1, affinityMode: "STRICT_ROLE_ZONE" }` and `count: 2` (or `2 × shards`).
2. Adaptor provisions primary-labeled VMs in `cn-hangzhou-i` (`vsw-a`, tag `cpa:role=primary`) and replica-labeled VMs in `cn-hangzhou-j` (`vsw-b`, tag `cpa:role=replica`).
3. `CloudVmProvisionTask` registers each VM into `machine_info` with `rack=<zoneId>` and `extra_desc` carrying `role=PRIMARY` / `role=REPLICA`.
4. `POST /manage/cloudVm/planDeploy` matches each shard's primary to `cn-hangzhou-i` (`PRIMARY`) VMs and each replica to `cn-hangzhou-j` (`REPLICA`) VMs.

---

## 6. Flows

### 6.1 Provision and register (main flow)

```mermaid
sequenceDiagram
  autonumber
  participant O as Operator
  participant CT as CloudVmManageController
  participant TS as TaskService / task_queue
  participant T as CloudVmProvisionTask
  participant S as CloudVmService
  participant CL as CloudProviderAdaptorClient
  participant A as cloud-provider-adaptor
  participant M as MachineDeployCenter
  participant VM as Cloud VM
  O->>CT: POST /manage/cloudVm/provision (JSON)
  CT->>S: preview(req)  — same-VPC pre-check, preselections, estimate
  CT->>TS: addCloudVmProvisionTask(req) → taskId
  CT-->>O: GeneralResponse{data:{taskId}}
  Note over TS,T: TaskExecuteJob picks the task within 10 s
  T->>S: submitProvision → provision(req)
  S->>CL: createVm
  CL->>A: POST /v1/vms (HMAC, loopback)
  A->>VM: runInstances (+ key pair, user-data, security group)
  A-->>CL: 202 {operationId, vmIds}
  loop long-poll ?waitSeconds=30 until SUCCESS / FAILED / 30 min
    T->>S: getOperation(opId, waitSeconds=30)
    S->>CL: GET /v1/operations/{id}?waitSeconds=30
    Note over A: OperationPoller tracks cloud status + SSH probe
  end
  T->>VM: SSH `ls / | wc -l` as the global identity (retries)
  T->>S: registerToHostPool(vmId, useType)  (per VM)
  S->>M: addMachineRoom (if new) / addMachine(MachineInfo)
  S->>CL: PUT /v1/vms/{id}/host-pool {REGISTERED}
  T-->>TS: SUCCESS (task_step_flow updated; logs in /manage/task/flow)
  Note over M,VM: from now on an ordinary CacheCloud machine:<br/>per-minute collection, deployment candidate, Redis installed at first deploy
```

### 6.2 List / sync
`GET /manage/cloudVm/list` → `CloudVmService.listVms` → `client.listVms` (optionally `syncVms` first) → join with `machine_info` by private IP → cloud status and host-pool state side by side.

### 6.3 Unregister and release

```mermaid
sequenceDiagram
  autonumber
  participant O as Operator
  participant CT as CloudVmManageController
  participant T as CloudVmReleaseTask
  participant S as CloudVmService
  participant CL as CloudProviderAdaptorClient
  participant A as cloud-provider-adaptor
  participant M as MachineDeployCenter / MachineCenter
  O->>CT: POST /manage/cloudVm/release {vmIds, force}
  CT->>CT: addCloudVmReleaseTask → taskId
  CT-->>O: {taskId}
  T->>M: getMachineInstanceInfo(ip) per VM
  alt instances still on the machine
    T-->>CT: ABORT "机器下仍有实例"
  end
  T->>S: unregisterFromHostPool(vmId)
  S->>M: removeMachine(info)  (available = 0)
  S->>CL: PUT host-pool {REMOVED}
  T->>S: deleteVm(vmId, force)
  S->>CL: POST /v1/vms/{id}/delete
  CL->>A: (HMAC) → 202 operation
  loop long-poll waitFor=all until SUCCESS / FAILED
    T->>S: waitOperations(ids, 30, all)
  end
  Note over A: cloud releases the instance; cloud_vm.status → TERMINATED
```

### 6.4 Adopting an existing VM
VMs created outside the adaptor (console, Terraform) are imported with `POST /v1/vms/sync` (`managed=0`); the operator calls `POST /manage/cloudVm/register?vmId=&useType=` directly — `registerToHostPool` performs the same SSH check, room creation and write-back. `DELETE_VM` on an adopted VM is refused by the adaptor (`managed=0`, 409); release tasks for such VMs only unregister.

---

## 7. Network & security

### 7.1 Connectivity matrix

| From | To | Port | Purpose | Must be opened in |
|---|---|---|---|---|
| cachecloud-web | adaptor, **same VM** `127.0.0.1:8081` | 8081 | REST + HMAC | loopback only; no LB, no firewall rule |
| adaptor (ops host) | MySQL `cloud_provider_adaptor` | 3306 | persistence | DB grants |
| adaptor (ops host) | `*.aliyuncs.com`, `ec2/sts.<region>.amazonaws.com` | 443 | cloud APIs | egress |
| adaptor (ops host) | VMs in the home VPC | 22 | SSH readiness probe (same reachability as cachecloud-web) | cloud SG admits `home.private-ip/32` |
| cachecloud-web (ops host) | VMs | 22 | SSH (deploy, config push, collection) | cloud SG |
| cachecloud-web (ops host), application hosts | VMs | 6379–65535 | Redis, sentinel, cluster bus | cloud SG (`allow-redis-cidrs`) |
| VMs | Redis resource repository (`system_resource`) | 80/443 | `wget` of Redis builds at deploy time | egress |
| *local dev* adaptor + cachecloud-web | Docker VM containers `172.28.0.x` on `cpa-devnet` | 22, 6379–65535 | same traffic; Linux routes bridges, macOS/Windows → run both as containers on `cpa-devnet` | Docker network membership |
| *local dev* Docker VM containers | `cpa-dev-repo` (nginx on `cpa-devnet`) | 80 | `wget` of Redis builds inside the container | repository URL reachable from the container |

### 7.2 Security group created by the adaptor (`cachecloud-redis-sg`, per VPC)

| Direction | Protocol / ports | Source | Backed by |
|---|---|---|---|
| ingress | tcp/22 | `cpa.bootstrap.allow-ssh-cidrs` (defaults to the ops host `/32`) | `SecurityGroupSpec.sshCidrs` |
| ingress | tcp/6379–65535 | `cpa.bootstrap.allow-redis-cidrs` (ops host + application CIDRs) | `redisCidrs` |
| ingress | all | the VM's subnet CIDR (cluster bus, sentinel gossip, migrations) | `intraCidr` |
| egress | all | 0.0.0.0/0 | — |

### 7.3 Secrets and identity
- The adaptor's client secret lives in cachecloud-web yml (`${CPA_CLIENT_CACHECLOUD_WEB_SECRET}`); the web module's resources are Maven-filtered, but this placeholder has no matching Maven property — verify after the build with `unzip -p … WEB-INF/classes/application-local.yml`.
- Cloud credentials never reach cachecloud-web: `GET /v1/credentials` returns masked values only.
- **SSH key pair**: CacheCloud's global pair stays where it is — the private key `/opt/ssh/id_rsa` (RSA) on the ops host, the public key handed to the adaptor via `CPA_BOOTSTRAP_SSH_PUBLIC_KEY`. The adaptor imports it into each region as the key pair `cachecloud-web` and binds it at launch; the cloud-init user-data writes it into `~cachecloud-open/.ssh/authorized_keys`. cachecloud-web logs in with `cachecloud.ssh.auth.type=2` exactly as for any other host (adaptor design §3.17; rotation is a CacheCloud-side procedure that appends the new public key over SSH).
- **VMs created with a different key pair (console/CLI)**: adoptable via `sync`, but `registerToHostPool`'s SSH check fails until CacheCloud's public key is added to `cachecloud-open` — the adaptor never holds that other private key.
- Actions are attributable: the adaptor records `cloud_operation.created_by = cachecloud-web`; cachecloud-web records the acting user in `task_queue` (`userInfo` param) and its logs.

---

## 8. Endpoints of `CloudVmManageController` (`/manage/cloudVm/*`, admin login required)

All responses are `GeneralResponse<T>` (`{success, status, error, data}`), JSON via `sendMessage`.

| Method | Path | Params / body | `data` |
|---|---|---|---|
| GET | `/manage/cloudVm/providers` | — | `[{code, name, authTypes}]` |
| GET | `/manage/cloudVm/credentials` | `providerCode?` | `List<CloudCredentialVO>` (masked) |
| GET | `/manage/cloudVm/regions` · `/zones` · `/specs` · `/images` | `credentialId`, `regionId`, (`zoneId` / `osType`) | lists; specs carry `eligible` / `ineligibleReason` |
| GET · POST | `/manage/cloudVm/launchSettings` | `credentialId, regionId, roleScope?` / JSON `SaveLaunchSettingRequest` (`DEFAULT\|DATA\|SENTINEL`) | saved + effective defaults & `VmRules` / saved `LaunchSettingVO` (400 with full problem list if invalid against live catalog) |
| GET | `/manage/cloudVm/vpcs` · `/subnets` | `credentialId, regionId, vpcId?, zoneId?` | pages |
| GET | `/manage/cloudVm/list` | `credentialId?, regionId?, zoneId?, placementRole?, status?, ip?, page, size, sync?` | `PageResult<CloudVmRowVO>` (cloud + host-pool state, incl. `placementRole`) |
| GET | `/manage/cloudVm/detail` | `vmId, refresh?` | `CloudVmVO` |
| POST | `/manage/cloudVm/preview` | JSON `CreateCloudVmRequest` (missing fields → `defaults.<provider>`) | `ProvisionPreview{spec, image, subnet, cidr, roomName, zoneAssignments, projectedMonthlyCost, problems[]}`; an invalid combination is a `GeneralResponse` listing **every** problem |
| POST | `/manage/cloudVm/provision` | JSON `CreateCloudVmRequest` (supports `zonePlan`, `placementRole`, `affinityGroup`) | `{taskId}` |
| POST | `/manage/cloudVm/planDeploy` | JSON `CloudDeployPlanRequest` (§5.4) | `CloudDeployPlanVO{deployInfoList, shortfalls[], warnings[]}` |
| POST | `/manage/cloudVm/register` | `vmId, useType?` | `CloudVmVO` (synchronous) |
| POST | `/manage/cloudVm/unregister` | `vmId` | `{vmId}` |
| POST | `/manage/cloudVm/release` | `vmIds, force?` | `{taskId}` |
| GET | `/manage/cloudVm/operation` | `operationId` | `CloudOperationVO` |
| GET | `/manage/cloudVm/task` | `taskId` | `TaskQueue` status + progress (existing `taskService.getTaskQueueById`) |

`CreateCloudVmRequest`: `{ credentialId, regionId, zoneId?, subnetId?, zoneSubnets?: [{zoneId, subnetId}], zonePlan?: {primaryZoneId, primarySubnetId, replicaZoneIds[], replicaSubnetIds[], replicasPerPrimary?, affinityMode?}, placementRole? (PRIMARY|REPLICA|SENTINEL|ANY), affinityGroup?, instanceType, imageId, vpcId, securityGroupId?, count, namePrefix, systemDiskGb?, dataDiskGb?, assignPublicIp?, sshMode?, osType?, useType?, tags? }` — no key material.

---

## 9. Impact on existing CacheCloud features

| Feature | Impact | Change |
|---|---|---|
| Machine list page (`/manage/machine`) | cloud VMs appear as ordinary machines with the new room names | none |
| Add machine page | unchanged; still the way to add non-cloud hosts | none |
| Delete machine (`MachineManageController.doDelete`, `:247`) | sets `available=0` only — the cloud instance keeps running and stays `REGISTERED` | **optional hook** (one call, try/catch): after `removeMachine`, `cloudVmService.notifyMachineRemoved(ip)` writes back `REMOVED`; the VM itself is released only through `/manage/cloudVm/release` |
| App deployment candidate pool | cloud VMs become candidates after registration, filtered by `room` / `use_type` like today | none (`mem` / `cpu` correct via mapping) |
| Per-minute machine collection / alerts | starts automatically for registered VMs | none |
| Redis install / deploy tasks | unchanged (`wget` from the resource repository onto the VM) | none; images must satisfy §2.3 |
| k8s pod features | not applicable (`k8sType=0`) | none |
| Admin login interceptor | new path needs an entry | `spring/spring-mvc.xml`: `<mvc:mapping path="/manage/cloudVm/*"/>` + `/manage/cloudVm/**` |
| Quartz / scheduling | none — tasks go through the existing `TaskExecuteJob` (`EnvUtil.isDev` does not skip it, so the jobs run locally) | none |
| Deployment topology | **new**: the adaptor is installed on the same VM (two `systemd` units, adaptor on loopback); the host must live inside the home VPC | runbook + `AGENTS.md` note |
| Build | no new Maven dependencies; two new packages (`task.tasks.cloud`, `web.vo.cloud`), one controller, one yml block | `mvn -B package` unchanged |
| Local profile | with the adaptor's **docker mode** the whole chain is real (containers with `cachecloud-open`/`cachecloud-open` match the seeded local `system_config`); with the in-memory `mock` provider the SSH step aborts by design — API-shape checks only | documented (§12) |
| Docs | `AGENTS.md` (new endpoints, config, sibling project), package readmes for `web.controller`, `web.service`, `web.vo`, `task`, `task.tasks`, `configuration`, `spring-mvc.xml` notes | updated in phase 10 |

---

## 10. Failure handling and compensation

| # | Failure | Detected in | Handling | Re-run |
|---|---|---|---|---|
| 1 | Adaptor unreachable / bad signature | `submitProvision` → `CloudAdaptorException` | task `ABORT`, nothing created | starts over |
| 2 | Cloud rejects (quota, image not in zone, SG limit) | `createVm` → 422 `PROVIDER_ERROR` | `ABORT` with the provider message; no adaptor rows | after fixing, starts over |
| 3 | `CREATE_VM` operation `FAILED` / `TIMEOUT` | `waitOperation` | `ABORT`; some instances may exist (count > 1) — inspect `/manage/cloudVm/list` and release them | `operationId` is kept, so a re-run would wait on the same failed operation — clear the param or release first |
| 4 | SSH check fails (bootstrap/config mismatch, SG missing) | `checkSsh` | `ABORT` naming the IP and §3.3; VMs stay `RUNNING`, `NOT_REGISTERED` | re-run skips `submitProvision` / `waitOperation` and retries `checkSsh` |
| 5 | `registerToHostPool` fails midway (count > 1) | `registerMachine` | `ABORT`; `registeredIps` holds the done ones | continues with the remaining VMs |
| 6 | Write-back `REGISTERED` fails (adaptor down) | `registerToHostPool` step 6 | logged; the VM is usable; list view shows it registered by IP join | re-run `register` to retry the write-back |
| 7 | cachecloud-web dies while the task runs | orphaned `task_queue.status=RUNNING` | `/manage/task/execute?taskId=` after restart (not while another node still runs it) | completed steps skipped |
| 8 | Release: instances still on the machine | `checkNoInstances` | `ABORT` — never bypassed | offline the instances, re-run |
| 9 | Release: cloud delete fails after unregister | `waitOperation` | `ABORT`; machine already `available=0`, `REMOVED` written back | re-run skips unregister and retries the delete |
| 10 | VM deleted on the cloud console behind the adaptor's back | `sync` marks it `TERMINATED`; machine collection starts failing | `unregister` removes it from the pool; `release` is unnecessary | — |
| 11 | IP of a released VM is re-used by a new VM | `registerToHostPool` step 2 | `CONFLICT` if the existing row is online for another vmId; an offline row is re-enabled with the new `extraDesc` | — |
| 12 | Target VPC/region not reachable from the ops host (production) | `preview` (cachecloud-web) **and** `NetworkGuard` (adaptor) | refused **before any cloud call** — nothing created, nothing billed; `409 VPC_MISMATCH` names both VPC ids; peered VPCs go into both allow-lists after routing is verified | after fixing the request or the allow-lists |
| 13 | Adaptor started on a host whose real VPC differs from `cpa.network.home.*` | startup self-check | refuses to start until the declared home network is corrected | — |

---

## 11. Configuration

```yaml
# cachecloud-web: application-{local,test,online,open}.yml  (new block)
cachecloud:
  cloud:
    adaptor:
      base-url: http://127.0.0.1:8081          # co-located: the adaptor runs on the same VM (loopback)
      access-key: cachecloud-web
      secret-key: ${CPA_CLIENT_CACHECLOUD_WEB_SECRET}
      connect-timeout-ms: 3000
      read-timeout-ms: 45000                   # > long-poll waitSeconds (30)
      home-vpc-id: vpc-bp1xxxx                 # same-VPC pre-check; mirrors cpa.network.home.vpc-id
      home-region-id: cn-hangzhou
      allowed-vpc-ids: []                      # explicitly peered VPCs; mirrors cpa.network.allowed-vpcs
      room-level: zone                         # zone | region
      default-use-type: 0                      # 0 Redis专用 1 测试 2 混合 3 sentinel
      defaults:                                # launch preselections per provider (validated by the adaptor at preview)
        aliyun: { instanceType: ecs.g7.large, imageId: centos_7_9_x64_20G_alibase, zoneId: cn-hangzhou-i, systemDiskGb: 40, dataDiskGb: 200 }
        aws:    { instanceType: m6i.large,      imageId: ami-xxxxxxxxxxxxxxxxx,            zoneId: us-east-1a,  systemDiskGb: 40, dataDiskGb: 200 }
        docker: { instanceType: dev-2vcpu-4gb,  imageId: cpa-dev-vm:ubuntu-22.04,          zoneId: devnet-1,  systemDiskGb: 40, dataDiskGb: 0 }
```
The adaptor side must contain the matching client (`cpa.security.clients[]`), the same home VPC (`cpa.network.home.vpc-id`) and the bootstrap values of §3.3 — see adaptor design §11.

---

## 12. Verification plan

### 12.1 Local, end to end with Docker VMs (primary dev/CI loop)
The adaptor's **docker mode** (adaptor design §3.12, runbook §12.2 there) turns the local machine into a tiny "cloud": containers with static IPs on `cpa-devnet`, SSH on 22 as `cachecloud-open`, CacheCloud directories and tools. Nothing in cachecloud-web changes between this loop and production.

**Setup (Linux host; see adaptor design §12.2 for the containerized variant on macOS/Windows)**
1. `docker build -t cpa-dev-vm:ubuntu-22.04 cloud-provider-adaptor/docker/dev-vm`.
2. `docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d` → creates `cpa-devnet` (`172.28.0.0/24`) and starts MySQL (both schemas), Redis, `cpa-dev-repo` (Redis build tarballs under `docker/repo/redis/<name>-make.tar.gz`). Point the `system_resource` repository row (`type=1`) at `http://cpa-dev-repo` (no trailing `/redis` — `installRedisOnMachine` appends `systemResource.dir` = `/redis`).
3. Start the adaptor with the `local` profile (`cpa.docker.enabled=true`, `poll-interval-ms=2000`) and cachecloud-web with its `local` profile (seeded `cachecloud-open`/`cachecloud-open`, password auth) — both sides match by default, no key involved. *Optional key path:* `ssh-keygen -t rsa -b 4096 -f ~/.ssh/cachecloud-dev -N ""`, cachecloud-web config page `cachecloud.ssh.auth.type=2` + `cachecloud.public.key.pem=/home/<user>/.ssh/cachecloud-dev`, adaptor `cpa.bootstrap.ssh-mode=keypair CPA_BOOTSTRAP_SSH_PUBLIC_KEY=$(cat ~/.ssh/cachecloud-dev.pub)`; new containers get the key, existing ones keep theirs; never the production key.

**Checklist** (run by an operator or an AI agent, pasted into `docs/work/<slug>/verification-log.md`)

| # | Action | Expected |
|---|---|---|
| 1 | `GET /manage/cloudVm/providers` | contains `docker` (`本地Docker(开发)`) |
| 2 | `GET /manage/cloudVm/credentials` | `local-docker` (`RUNTIME_IDENTITY`) auto-seeded; `regions` → `local`; `zones` → `devnet-1`; `specs` → `dev-*` with `dev-1vcpu-2gb` ineligible; `images` → `cpa-dev-vm:*` |
| 3 | `POST /manage/cloudVm/provision` `{credentialId, regionId:"local", zoneId:"devnet-1", instanceType:"dev-2vcpu-4gb", imageId:"cpa-dev-vm:ubuntu-22.04", vpcId:"vpc-local", subnetId:"subnet-devnet", count:2, namePrefix:"redis-dev-", useType:0}` | `taskId`; `/manage/task/flow?taskId=`: `submitProvision → waitOperation` (long poll) `SUCCESS` within seconds, `checkSsh` `SUCCESS` (real SSH login), `registerMachine` creating room `docker-devnet-1` and two `machine_info` rows (`ip` `172.28.0.11/12`, `mem=4`, `cpu=2`, `disk=40`, `dis_type=1`, `extra_desc` with `vmId=`) |
| 4 | `docker ps --filter label=cpa.managed=true`; `ssh cachecloud-open@172.28.0.11` | two containers `cpa-vm-<id>`; login works |
| 5 | Deploy a standalone Redis app on a new machine from the CacheCloud UI | `RedisServerInstallTask` downloads the build from `cpa-dev-repo` **inside the container** and starts Redis; instance `GOOD`; per-minute collection produces stats |
| 6 | `POST /manage/cloudVm/release` for one vmId | `ABORT` ("机器下仍有实例") while Redis runs; after offlining → unregister (`available=0`, `REMOVED`) → delete → container gone, `cloud_vm.status=TERMINATED` |
| 7 | `POST /v1/vms/{id}/stop` / `start` on the other VM | `STOPPED` → `RUNNING`; container keeps `172.28.0.12`; `machine_info.ip` still valid |
| 8 | `POST /v1/local/reset` after releasing | all `cpa.managed=true` containers removed; IPs back in the pool |
| 9 | Same-VPC negative: restart the adaptor with `--cpa.network.enforce-mode=strict --cpa.network.home.provider-code=docker --cpa.network.home.region-id=local --cpa.network.home.vpc-id=vpc-local`; `POST /v1/vms` with `vpcId:"vpc-other"`, and `/manage/cloudVm/preview` with the same body (`home-vpc-id: vpc-local` in cachecloud-web) | adaptor `409 VPC_MISMATCH` (home id in `data`), no container created; cachecloud-web refuses in `preview` before calling the adaptor; the same request with `vpcId:"vpc-local"` succeeds; `POST /v1/vpcs` refused in strict mode |
| 10 | Primary/replica zone-labeled affinity (M4): `POST /manage/cloudVm/provision` with `count:2`, `zonePlan:{primaryZoneId:"devnet-1", primarySubnetId:"subnet-devnet-1", replicaZoneIds:["devnet-2"], replicaSubnetIds:["subnet-devnet-2"], replicasPerPrimary:1, affinityMode:"STRICT_ROLE_ZONE"}`; then `POST /manage/cloudVm/planDeploy` (`topology:SENTINEL`, `replicasPerShard:1`, `primaryZoneId:"devnet-1"`, `replicaZoneIds:["devnet-2"]`, `affinityMode:"STRICT_ROLE_ZONE"`) | 2 containers created with labels `cpa.zone=devnet-1,cpa.role=PRIMARY` and `cpa.zone=devnet-2,cpa.role=REPLICA`; `machine_info` rows carry `rack=devnet-1`/`devnet-2` and `extra_desc` `role=PRIMARY`/`REPLICA`; `planDeploy` assigns master to `devnet-1` IP and slave to `devnet-2` IP; requesting `replicasPerShard:2` returns actionable `shortfalls[]` for `devnet-2` `REPLICA` without co-locating master and slave |

What this loop proves (and the in-memory mock cannot): the SSH bootstrap matches CacheCloud's global identity, the network path on ports 22/6379, `machine_info` mapping, room creation, Redis installation by `wget`, release guards, the same-VPC rule. What it cannot: real cloud latency, security groups, quotas, STS auth types, billing.

#### 12.1.1 Scripted loop — `cachecloud-web/script/cloud-vm-e2e.sh`

Steps 1–8 of the checklist above are scripted (steps 9–10 are still manual):
```bash
bash cachecloud-web/script/cloud-vm-e2e.sh      # 需要 dev 栈已起、镜像已构建、jar/war 已打包
```
It starts both processes itself (adaptor `local` + docker provider, cachecloud-web `local`), drives the **web** admin JSON API, polls `task_step_flow` in MySQL, and asserts on `cloud_vm` / containers / `machine_info` / `machine_room` plus a real SSH login; then it releases the VM and asserts the cleanup. `cloud-provider-adaptor/script/local-loop.sh` remains the adaptor-only loop (HMAC API, no web side).

Three things the scripted loop relies on (each was a real defect the script caught):
- **`task_step_flow.status` is `TaskStepFlowEnum.TaskFlowStatusEnum`** — `READY(0)/RUNNING(1)/ABORT(2)/SUCCESS(4)/SKIP(5)`; the comment in `sql/3.3.sql` is stale (`1=成功`, `4=失败`) — read the enum, not the schema comment.
- **The task queue has no resident consumer** — after `POST /manage/cloudVm/provision` you must trigger `GET /manage/task/execute?taskId=<id>` (it runs the task in a background thread); then poll `task_step_flow` for the per-step status.
- **Server-generated timestamps must be compared in the database** — `create_time`/`update_time` come from the MySQL server, so when the JDBC `serverTimezone` differs from the server timezone the read-back value is shifted (8 h in the dev stack) and any elapsed-time logic misfires. The adaptor therefore computes ages with `NOW() - INTERVAL …` / `TIMESTAMPDIFF(…)` inside SQL; the dev MySQL container is pinned to `Asia/Shanghai` to match `serverTimezone`.
- The redis binary repository row is `system_resource` **type=1** and its `dir` must be `/redis` (the URL is `repository.url + repository.dir + "/" + <name>-make.tar.gz`); the script fixes it before the run.

### 12.2 Local, API shape only — in-memory mock (`cpa.mock.enabled=true`)
1. `GET /manage/cloudVm/providers` → `mock`; create a `RUNTIME_IDENTITY` credential; metadata endpoints return canned data.
2. `POST /manage/cloudVm/preview` → resolved spec; `POST /manage/cloudVm/provision` → `taskId`; `/manage/task/flow?taskId=` shows `submitProvision → waitOperation` succeeding and `checkSsh` aborting on `192.0.2.x` (expected — not routable).
3. Negative paths needing no host: release with a running instance → `ABORT`; register an IP online for another vmId → conflict message; wrong HMAC secret → 401 as `CloudAdaptorException`; `waitSeconds=31` → 400.

### 12.3 Real-environment smoke test (per cloud)
Provision one VM through the task, confirm SSH login as the CacheCloud user, deploy a test standalone Redis app on it (Redis installed by `wget`), then release through the task; one cross-account `ASSUME_ROLE` credential on AWS via the `assume-role-template` documents.

### 12.4 Build checks
`mvn -B package` (JDK 11) → `cachecloud-web.war`; `unzip -p cachecloud-web/target/cachecloud-web.war WEB-INF/classes/application-local.yml | grep secret-key` shows the untouched placeholder.

---

## 13. Future extensions (not in v1)
- **UI tab** `manage/machine/index` → "云主机" (`templates/manage/machine/cloudVmList.html`) wired to the JSON endpoints of §8 (incl. an instance-type / launch-defaults form backed by `/manage/cloudVm/launchSettings`); the instance-type select renders `name (vCPU vCPU, memoryGb GB)` with ineligible options `disabled` and the reason as suffix — "— vCPU低于下限" / "— arm64未启用" / "— 规格族未允许" / "— 该可用区不可用" — plus the monthly cost estimate when known.
- **Reconciliation job** (`CloudVmReconcileJob`, Quartz): compare `cloud_vm` (RUNNING) with `machine_info` daily; report VMs deleted/stopped behind CacheCloud's back.
- **Adopt-and-register in one call** for VMs from `sync`.
- **Token broker integration** for `STS_TOKEN` credentials (refresh via `PUT /v1/credentials/{id}` from an internal STS broker).
- **Pre-installing Redis builds** right after registration using the existing `ResourceService.pushDir` to shorten the first deployment.
- **SSH key rollout task** (`CloudVmSshKeyRolloutTask`) for key rotation over existing hosts.
