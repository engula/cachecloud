# Feature Brief — m4-adaptor-feature-completion (Milestone M4)

- **Slug:** `m4-adaptor-feature-completion`
- **Branch:** `feat/cloud-provider-vm-hosts`
- **Milestone:** M4 (`docs/plans/2026-12-01-milestones.md` §6)
- **Autonomy:** L1 (security-sensitive areas: credential crypto/masking/expiry, strict NetworkGuard, Swagger/API docs; full Agent 2 review + human exit gate)

## Goal
Complete all cloud-agnostic features of `cloud-provider-adaptor` (plus minimal `cachecloud-web` integration hooks where M4 enables server endpoints: `/v1/launch-settings` wiring in `CloudVmServiceImpl.preview` and long-poll verification), verified locally against `docker` and `mock` providers without adding real cloud SDKs (M5/M6).

## Scope (M4.1–M4.8)
1. **M4.1 Full credential management**: `STS_TOKEN` & `ASSUME_ROLE` validation matrix, defaults, `externalId` generation, `baseSource` rules (`RUNTIME` rejected on `aliyun`), verify-on-create (`GetCallerIdentity`), `verify`/`reset`/`assume-role-template`, STS expiry guard (`CREDENTIAL_EXPIRED`/`CREDENTIAL_EXPIRING`, poller branch), complete masking & delete-reference guard, audit for all actions.
2. **M4.2 VPC / subnet management**: `CloudVpc`/`CloudSubnet` entities/DAOs/mappers, `NetworkService` (`list`, `sync`/adopt `managed=0`, async `create`/`delete` through `OperationService` + `OperationPoller`), `VpcController` (`/v1/vpcs/**`), `SubnetController` (`/v1/subnets/**`), Docker single-network adoption & `createVpc` refusal.
3. **M4.3 Launch rules, runtime launch settings, zone-labeled affinity & catalog**: `PriceTable` + `price-table.json` + `POST /v1/prices/reload`, `InstanceCatalogService` (`allowed-families` → `FAMILY_NOT_ALLOWED`, prices, sorting), `InstanceSpecSelector`, `ZonePlanner` (`ZonePlan` primary/replica slots + `zoneSubnets` round-robin), `LaunchRequestValidator` (all problems at once, `subnet.zoneId == slot.zoneId`, `STRICT_ROLE_ZONE` disjoint zones, `validateLaunchDefaults`), `LaunchSettingService` + `LaunchSettingController` (`GET/PUT /v1/launch-settings`, `cloud_launch_setting` `DEFAULT|DATA|SENTINEL`, live validation on save + audit), `VmService` multi-zone/multi-role `estimate`/`create` (Docker multi-zone `devnet-1`/`devnet-2` + `cpa.zone`/`cpa.role` labels), plus `cachecloud-web` `preview` reading saved launch settings and integration §12.1 step 10.
4. **M4.4 Long polling**: `OperationWaitRegistry`, `OperationController` `waitSeconds` (0..`wait-max-seconds`), batch `ids` + `waitFor=any|all`, register-then-recheck race closure, poller wake-up.
5. **M4.5 Same-VPC rule (strict)**: `InstanceMetadataDetector` (Aliyun/AWS IMDSv2 with recorded-fixture tests, 1s timeout), `NetworkGuard` (`strict`/`warn`/`off`), `StartupValidator` strict self-check, enforcement in `VmService.{create,estimate}` and `NetworkService.{createVpc,createSubnet}`, SG CIDR defaults from `home.private-ip`, integration §12.1 step 9 live verification.
6. **M4.6 Error mapping & throttling**: `ProviderException` → 422 payload everywhere, `OperationPoller` throttling skip-tick without failing op, `request_json` whitelist verification, `GlobalExceptionHandler` async endpoint handling.
7. **M4.7 API documentation & schemas**: Springfox Swagger covering all `/v1/**` endpoints with `X-CPA-*` global headers; module `README.md` with request/response examples and updated `package-readme.md`s.
8. **M4.8 Feature-complete local regression**: Extended `script/local-loop.sh` covering all auth types, VPC sync, launch rules/settings, estimates, long poll, strict-mode negative (step 9), zone-labeled primary/replica + `planDeploy` (step 10), and release/reset.

## Non-goals
- Alibaba Cloud SDK (`provider.aliyun`) → M5.
- AWS SDK (`provider.aws`) → M6.
- CacheCloud Web UI pages → Future extension (§13).
