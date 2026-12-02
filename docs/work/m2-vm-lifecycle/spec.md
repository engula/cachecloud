# Spec — m2-vm-lifecycle

## Functional requirements (EARS)
- FR-1: WHEN a mutating resource action is submitted via `OperationService.submit` THE SYSTEM SHALL reject with 409 `CONFLICT` if a `RUNNING` operation already exists on that resource (including `cloud_vm.create_operation_id`), insert `PENDING`, run the sync callback (marking `FAILED` on `ProviderException` and rethrowing 422), and mark `RUNNING` (or `SUCCESS` immediately for `REBOOT_VM`).
- FR-2: WHEN `OperationPoller.pollOnce()` runs THE SYSTEM SHALL load up to 50 `RUNNING` operations ordered by `update_time`, group them by `(credentialId, regionId)`, invoke at most one `listInstances` per group per tick (skipping the tick on `ProviderException.isThrottling()`), update VM rows, complete `CREATE_VM` only when every VM in the batch is `RUNNING` and passes `SshProbe` (unless `ssh-probe-enabled=false`), complete `START_VM`/`STOP_VM`/`DELETE_VM` on reaching `target_status` (or gone on delete), clear `cloud_vm.target_status`, and fail operations exceeding `timeout-minutes` from `create_time` (or `ssh-probe-timeout-minutes` during SSH probe) with `TIMEOUT`.
- FR-3: WHEN `POST /v1/vms` is called THE SYSTEM SHALL validate `count` ∈ [1,10], `chargeType=PostPaid`, eligible spec in catalog, and `subnet ∈ vpc` (live via `provider.listSubnets()`, accepting `subnet-devnet` alias for docker), create `cloud_operation` + `cloud_vm` rows (`instance_id=NULL`, `create_operation_id=op.id`), call `provider.runInstances`, back-fill `instance_id`s, record safe whitelisted `request_json` (no secrets/user-data), and return HTTP 202 with `vmIds`.
- FR-4: WHEN power actions (`start`/`stop`/`reboot`/`delete`) are called on a VM THE SYSTEM SHALL run through `OperationService` returning HTTP 202; `delete` SHALL reject `host_pool_status == REGISTERED` with 409 `CONFLICT` unless `force=true` and reject `managed == 0` with 409 `CONFLICT`; stop/start on Docker containers SHALL preserve the static IP.
- FR-5: WHEN `POST /v1/vms/sync` runs THE SYSTEM SHALL refresh matching DB rows, adopt unknown provider instances as `managed=0` (for docker, only `cpa.managed=true` containers), and mark missing non-`TERMINATED` rows as `TERMINATED` (if `TERMINATING`) or `UNKNOWN` (otherwise); released Docker IPs SHALL be reusable by subsequent VM creations.
- FR-6: WHEN `PUT /v1/vms/{id}/host-pool` is called with `REGISTERED` or `REMOVED` THE SYSTEM SHALL update `cloud_vm.host_pool_status` and return the updated `VmVO`.
- FR-7: WHEN `script/local-loop.sh` runs against a local Docker + MySQL environment THE SYSTEM SHALL demonstrate create → poll `SUCCESS` → SSH probe → power cycle (preserving IP) → host-pool delete guard → delete → IP reuse → `/v1/local/reset` cleanly with exit code 0.

## Acceptance scenarios
- AC-1 (FR-1): `OperationServiceTest`, `OperationControllerTest` pass.
- AC-2 (FR-2): `OperationPollerTest`, `SshProbeTest` pass.
- AC-3 (FR-3, FR-4, FR-5, FR-6): `VmServiceTest`, `SshKeyPairServiceTest`, `VmControllerTest` pass.
- AC-4 (FR-7): `bash cloud-provider-adaptor/script/local-loop.sh` passes end to end against real Docker containers and MySQL; full reactor build `mvn -B package` green.
