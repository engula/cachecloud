# Code & Spec Review — m2-vm-lifecycle

## Round 1 (`5ce3dd8..82bdd7c`)
- **Agent:** Agent 2 M2 Reviewer (fresh `research` subagent)
- **Date:** 2026-12-01
- **Verdict:** `SPEC: ❌ 3 issue(s)` · `Ready: With fixes`

### Findings addressed in Round 1 fixes
1. **[Critical] `OperationPoller.evaluateCreateVm` stale DB status fallback:** Fixed to require live provider `RUNNING` status and live `privateIp` per tick (never falling back to stale DB status when an instance disappears mid-batch); added `OperationPollerTest#batchCreateDoesNotCompleteWhenRunningVmVanishesMidBatch`.
2. **[Important] `OperationService.submit` TOCTOU concurrency race:** Added Guava `Striped.lock(64)` around `hasRunning` + `operationDao.insert` (released before calling `syncPart`); also preserved `CpaException` error codes in failure tracking.
3. **[Important] Partial `runInstances` failure losing `result_json` and leaving `target_status`:** Added `OperationService.PartialFailureException` carrying partial `resultJson` for kept VMs, cleared `target_status` on kept rows, deleted unbacked rows, guarded `returned != vmIds.size()`, and added `VmServiceTest#createPartialProviderReturnPreservesResultJsonClearsTargetStatusAndDeletesUnbacked`.
4. **[Important] `VmService.sync` `uk_instance` duplicate key risk under `vpcId` filter / cross-credential:** Added `vmDao.selectByCloudId` fallback before inserting as `managed=0`; added `VmServiceTest#syncWithVpcFilterUpdatesExistingUkInstanceRowInsteadOfInsertingDuplicate`.
5. **[Important] `OperationPoller.pollOnce` per-group exception isolation:** Moved `providerRegistry.get` into the `CpaException` guard and wrapped each group call in `try/catch`; added `OperationPollerTest#failingGroupDoesNotStarveHealthyGroupInSameTick` and completion log in `evaluateDeleteVm`.
6. **[Important] `OperationPoller.sshProbeStartedAt` unbounded growth:** Prune entries on empty running set or when `runningOps.size() < BATCH_LIMIT`; added `OperationPollerTest#prunesStaleSshProbeEntriesWhenOperationLeavesRunningSet`.
7. **[Important] `SshProbe.isOpen` out-of-range port exception:** Validated `1..65535` and caught `Exception`; added `SshProbeTest#isOpenReturnsFalseForOutOfRangePort`.
8. **[Important] Untrimmed `regionId`/`vpcId` propagation:** Stored trimmed values on `ResolvedLaunch` and passed consistently into DB, provider, and `VmBootstrapService.buildSafeRequestJson`.
9. **[Important] Hardcoded default secret fallback in `script/local-loop.sh`:** Required `CPA_SK` via environment variable (`:?`), added `EXIT` cleanup trap for temp file, matched `local-docker` credential by name, and switched error text to Chinese.
10. **[Important] Unit test coverage gaps:** Added missing endpoint/error/log-hygiene tests across `OperationControllerTest`, `VmControllerTest`, `VmServiceTest`, `SshKeyPairServiceTest` (125 → 136 tests).

## Round 2 (Delta Review — `82bdd7c..fb6c712`)
- **Agent:** Agent 2 M2 Delta Reviewer (fresh `research` subagent)
- **Date:** 2026-12-01
- **Verification:** Fresh `mvn -pl cloud-provider-adaptor test` → `Tests run: 136, Failures: 0, Errors: 0, Skipped: 0`; `bash -n cloud-provider-adaptor/script/local-loop.sh` → exit 0.
- **Findings verified:** 10 / 10 Round 1 findings resolved (1 Critical + 9 Important), 0 new Critical/Important issues introduced.
- **Verdict:** `SPEC: ✅ compliant` · `Ready: Yes`
