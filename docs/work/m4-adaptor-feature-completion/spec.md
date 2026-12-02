# Technical Specification — m4-adaptor-feature-completion (Milestone M4)

**Source of Truth:**
- `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` (§3.2, §3.6, §3.7, §3.12–§3.18, §4.2, §5.3, §6.1–§6.6, §7–§11)
- `docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md` (§3.5, §4.4, §5.4, §8, §12.1 steps 9–10)
- `docs/plans/2026-12-01-milestones.md` (§6)

---

## FR-1: Full Credential Management (M4.1)
- Support all 4 `CredentialAuthType` values: `AK_SK`, `STS_TOKEN`, `ASSUME_ROLE`, `RUNTIME_IDENTITY`.
- Enforce the §3.13 validation matrix (400 `INVALID_PARAM`):
  - `AK_SK`: `accessKeyId`, `accessKeySecret` required; `securityToken`, `roleArn`, `externalId` forbidden.
  - `STS_TOKEN`: `accessKeyId`, `accessKeySecret`, `securityToken`, `tokenExpiration` (must be in the future) required; `roleArn` forbidden.
  - `ASSUME_ROLE`: `roleArn` required & format-validated (`aliyun` → `^acs:ram::\d+:role/.+`, `aws` → `^arn:aws(-[a-z0-9]+)?:iam::\d{12}:role/.+`, `mock`/`docker` → either or `^arn:mock:.+`/`^role:.+`); `baseSource` defaults to `STORED`; `STORED` requires `accessKeyId` + `accessKeySecret`; `RUNTIME` forbids `accessKeyId`/`accessKeySecret` and is rejected on `aliyun` (400); `securityToken` forbidden; `externalId` generated (random 16 alphanumeric chars) when omitted and returned once on create; `roleSessionName` defaults to `cachecloud-provider-adaptor`; `roleSessionDurationSeconds` defaults to `cpa.credential.default-role-duration-seconds` (900–43200).
  - `RUNTIME_IDENTITY`: all secret and role fields forbidden.
- Verify-on-create & update (`verify=true` default): calls `provider.verifyCredential(dto)` → saves `identity_arn`, `last_verify_time`, `last_verify_ok`, `last_verify_message`; on `ProviderException` throws 422 without persisting.
- `SecretFingerprint` duplicate detection (409 `CONFLICT`) using `(providerCode, authType, discriminator)` (`ak` for `AK_SK`/`STS_TOKEN`, `roleArn` for `ASSUME_ROLE`, `"runtime"` for `RUNTIME_IDENTITY`).
- Delete protection: 409 `CONFLICT` when referenced by any non-terminated `cloud_vm` or any `cloud_vpc`/`cloud_subnet` row.
- `STS_TOKEN` expiry guard: `CredentialService.loadDto(id)` rejects expired (`CREDENTIAL_EXPIRED`, 409) and expiring within `token-expiry-warn-minutes` (`CREDENTIAL_EXPIRING`, 409) when creating new resources (via `loadDtoForWrite` / `loadDto`); `OperationPoller` marks running operations `FAILED` (`CREDENTIAL_EXPIRED`) when their `STS_TOKEN` expires.
- Endpoints: `GET /v1/credentials`, `GET /v1/credentials/{id}`, `POST /v1/credentials?verify=true`, `PUT /v1/credentials/{id}?verify=true`, `DELETE /v1/credentials/{id}`, `POST /v1/credentials/{id}/verify`, `POST /v1/credentials/{id}/reset`, `GET /v1/credentials/{id}/assume-role-template` (`ASSUME_ROLE` only, 400 otherwise).
- `AssumeRoleTemplateService`: returns AWS trust policy (containing `sts:ExternalId`), least-privilege EC2/VPC/STS permission policy, and `aws iam` commands; Alibaba Cloud RAM trust policy + authorization policy + `aliyun ram` commands.
- `CredentialMasker`: masks `accessKeyId`, `roleArn` account ID, `externalId`; never returns plaintext secret or `securityToken`; `expiresSoon` computed from `tokenExpiration` vs `token-expiry-warn-minutes`.
- Audit: `cloud_audit_log` row for `VIEW`, `CREATE`, `UPDATE`, `DELETE`, `VERIFY`, `RESET` with masked detail.

## FR-2: VPC & Subnet Management (M4.2)
- Entities & MyBatis DAOs/mappers: `CloudVpc` (`cloud_vpc`), `CloudSubnet` (`cloud_subnet`).
- `NetworkService`:
  - `listVpcs` / `listSubnets` (paginated DB query).
  - `syncVpcs(credentialId, regionId)` / `syncSubnets(credentialId, regionId, vpcId)`: upserts live provider VPCs/subnets as `managed=0` (preserving `managed=1` on rows created by CPA), returns `{synced, adopted}`.
  - `createVpc` / `createSubnet`: runs `NetworkGuard` first (refuses `createVpc` in `strict` mode → 409 `VPC_MISMATCH`; validates `createSubnet.vpcId` in `NetworkGuard`); runs through `OperationService.submit` (`CREATE_VPC` / `CREATE_SUBNET`) → returns 202 `OperationVO`. Docker mode: `createVpc`/`createSubnet` throws 409 `CONFLICT` (local network is pre-created via Docker Compose and adopted via `sync`).
  - `deleteVpc(id)` / `deleteSubnet(id)`: refuses `managed=0` (409 `CONFLICT`); refuses VPC with remaining subnets or VMs, and subnet with remaining active VMs (409 `CONFLICT`); runs through `OperationService.submit` (`DELETE_VPC` / `DELETE_SUBNET`) → returns 202 `OperationVO`.
- `OperationPoller` handles `CREATE_VPC`, `DELETE_VPC`, `CREATE_SUBNET`, `DELETE_SUBNET` (marks `SUCCESS` when `Available` on create or gone on delete, updating DB row status or deleting DB row).
- Controllers: `VpcController` (`/v1/vpcs/**`) & `SubnetController` (`/v1/subnets/**`).

## FR-3: Launch Rules, Runtime Launch Settings, Zone-Labeled Affinity & Catalog (M4.3)
- `PriceTable` + `classpath:price-table.json` + `POST /v1/prices/reload` → `{entries}`; `HOURS_PER_MONTH = 730`; unknown spec → `null`.
- `InstanceCatalogService`: wraps `MetadataService.listInstanceSpecs`, enriches each spec with `allowed-families` eligibility (`FAMILY_NOT_ALLOWED`), `hourlyPrice`, `monthlyEstimate`, and sorts by `(cpu, memoryMb, instanceType)`.
- `InstanceSpecSelector` (pure): `requested → roleScope setting → DEFAULT setting → caller/YAML default → first eligible → null`.
- `ZonePlanner` (pure): supports `zonePlan` (`primaryZoneId`, `primarySubnetId`, `replicaZoneIds`, `replicaSubnetIds`, `replicasPerPrimary`, `affinityMode`), `zoneSubnets[]` round-robin, and single `(zoneId, subnetId)` → returns `List<VmPlacementSlot {slotIndex, placementRole, shardIndex, zoneId, subnetId}>`.
- `LaunchRequestValidator` (pure): collects **all** problems in one 400 `INVALID_PARAM` (count 1–10, `PostPaid`, `subnet ∈ vpc` AND `subnet.zoneId == slot.zoneId`, valid zones in region, spec eligible in every planned zone, `STRICT_ROLE_ZONE` disjoint primary/replica zones, image id/name + arch match, disk bounds 10–2048 GB, `namePrefix` charset/length); also `validateLaunchDefaults` for `PUT /v1/launch-settings`.
- `LaunchSettingService` + `LaunchSettingController`: `GET/PUT /v1/launch-settings`, `cloud_launch_setting` (`DEFAULT | DATA | SENTINEL`), save-time validation against live catalog + `VmRules`, audit log (`LAUNCH_SETTING` / `UPDATE`), fallback merge chain `DATA|SENTINEL → DEFAULT → YAML`.
- `VmService.{estimate,create}`: uses `NetworkGuard` → `ZonePlanner` → `LaunchSettingService` effective defaults → `LaunchRequestValidator` → `InstanceSpecSelector` → `runInstances` grouped by `(zoneId, subnetId, placementRole)` with tags `cpa:zone`, `cpa:role`, `cpa:affinity-group`. `DockerCloudProvider` supports multi-zone subnets (`subnet-devnet-1` / `subnet-devnet-2` + legacy `subnet-devnet`) and attaches Docker labels `cpa.zone`, `cpa.role`, `cpa.affinityGroup`.
- `cachecloud-web` `CloudVmServiceImpl.preview` consults `GET /v1/launch-settings` (best-effort) before YAML defaults so saved runtime defaults take effect automatically.

## FR-4: Long Polling (M4.4)
- `OperationWaitRegistry`: `ConcurrentHashMap<Long, Set<DeferredResult<...>>>` supporting single-op and multi-op (`ids` + `waitFor=any|all`) waiters, register-then-recheck pattern to avoid lost wake-ups, timeout returns 200 with current operation state, `waitSeconds > cpa.operation.wait-max-seconds` → 400 `INVALID_PARAM`.
- `OperationController`: returns `DeferredResult<ResponseEntity<ApiResponse<?>>>` when `waitSeconds > 0`, immediate 200 when `waitSeconds == 0` or already terminal; 404 for unknown single id.
- `OperationPoller` & `OperationService`: notify `OperationWaitRegistry.complete(opId)` whenever an operation reaches `SUCCESS` or `FAILED`.

## FR-5: Same-VPC Rule (`NetworkGuard` & `InstanceMetadataDetector`, M4.5)
- `InstanceMetadataDetector`: probes Aliyun (`100.100.100.200`) and AWS IMDSv2 (`169.254.169.254`, PUT token then GET) with configurable `metadataTimeoutMs` (default 1000 ms), never throws, pluggable HTTP fetcher for recorded-fixture unit tests.
- `NetworkGuard`: evaluates `enforce-mode` (`strict` / `warn` / `off`):
  - `strict`: requires `regionId == home.regionId` AND (`vpcId == home.vpcId` OR `vpcId ∈ allowedVpcs`); else 409 `VPC_MISMATCH` with `{targetVpcId, targetRegionId, homeVpcId, homeRegionId, enforceMode}`. Refuses `createVpc` with 409 `VPC_MISMATCH`.
  - `warn`: logs WARN and returns warning string without blocking.
  - `off`: no-op.
- `StartupValidator`: in `strict` mode requires `home.vpcId` and `home.regionId`, runs `InstanceMetadataDetector` self-check, refuses startup if detected VPC/region disagrees with declared `home.*`, logs WARN if metadata unavailable.
- `VmBootstrapService`: defaults `allowSshCidrs` / `allowRedisCidrs` to `<home.private-ip>/32` when configured and explicit CIDRs are left at loopback default.

## FR-6: Error Mapping & Throttling (M4.6)
- `GlobalExceptionHandler`: handles `ProviderException` → 422 `PROVIDER_ERROR` (with `providerCode`, `providerErrorCode`, `providerMessage`, `providerRequestId`, `throttling`), `CpaException` → matching HTTP status, `AsyncRequestTimeoutException` cleanly, bean validation & malformed JSON → 400.
- `OperationPoller`: catches `ProviderException` with `throttling=true` and skips group for the current tick without failing operations (non-throttling provider errors logged/handled without crashing other groups).
- `request_json` whitelist check: verify no secrets/user-data persisted in `cloud_operation.request_json`.

## FR-7: Swagger Docs & Module README (M4.7)
- `SwaggerConfig`: covers all `/v1/**` controllers with global header parameters (`X-CPA-Access-Key`, `X-CPA-Timestamp`, `X-CPA-Nonce`, `X-CPA-Signature`) and clear API info.
- `cloud-provider-adaptor/README.md` with curl/request/response examples for all endpoint groups + updated `package-readme.md` for all new/modified packages.

## FR-8: Extended Local Loop Regression (M4.8)
- Extend `cloud-provider-adaptor/script/local-loop.sh` (and verify integration §12.1 steps 9 & 10 live) covering all auth types (mock), VPC/subnet sync, launch settings & rules, estimate, long poll, strict `VPC_MISMATCH` (step 9), zone-labeled `PRIMARY`/`REPLICA` + `planDeploy` (step 10), power-cycle, release, reset.

## Hard Constraints
- Java 8 APIs only (CI builds on JDK 1.8).
- Zero real cloud SDK dependencies in M4.
- Zero real secrets or secret-like defaults in code/tests/scripts/logs.
- Chinese comments, log messages, and user-facing error messages; English identifiers.
- Deterministic unit tests (`Clock` injection, mocked HTTP/providers, no live cloud/DB/docker dependencies).
