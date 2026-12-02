# Code Review 01 — m4-adaptor-feature-completion (Milestone M4)

**Branch:** `feat/cloud-provider-vm-hosts`  
**Reviewer:** Agent 2 (Independent Read-Only Reviewer, two rounds)

---

## Round 1 (`a5ad916..1b1ad00`)
- **Verdict:** `SPEC: ❌ gaps`, `Ready: No`
- **Hard constraints:** ✅ Java 8 APIs only · ✅ zero real cloud SDKs · ✅ parameterized MyBatis SQL (`#{}`) · ✅ zero secret leaks
- **Findings:** 3 Critical, 4 Important, 5 Minor:
  1. *(Critical)* `CredentialService.update`: clearing secrets (`""`) stored empty string instead of `NULL` (breaking later decrypt), and switching `ASSUME_ROLE` from `STORED → RUNTIME` left stale encrypted AK/SK in DB.
  2. *(Critical)* `OperationWaitRegistry`: TOCTOU race between `addEntry` (`computeIfAbsent`) and `removeEntry` (`remove(opId, set)`) could silently drop active long-poll waiters.
  3. *(Critical)* `VmService.create`: `clientToken` omitted subnet/group disambiguator, causing idempotency collision when multiple subnets existed in the same `zoneId`.
  4. *(Important)* `NetworkService.deleteVpc` / `deleteSubnet`: lacked active-VM (`status <> 'TERMINATED'`) reference guard specified in `spec.md` FR-2.
  5. *(Important)* `VmService.copyWithDefaults`: pre-filled `effectiveReq.instanceType` from defaults, bypassing `InstanceSpecSelector`'s fallback chain when caller omitted `instanceType`.
  6. *(Important)* `LaunchRequestValidator.validateZonePlan`: did not validate `replicaSubnetIds` against `subnetsById` / `vpcId` / `replicaZoneIds`.
  7. *(Important)* `cachecloud-web` `CloudVmServiceImpl.applySavedLaunchSettings`: did not copy saved `zonePlan` and could inject mismatched `subnetId` across zones.
  8. *(Minor)* `OperationController.parseIds` did not deduplicate repeated `ids`.
  9. *(Minor)* `OperationPoller.pollVpcGroup` wrote `null` status instead of `"Available"` when `live.getStatus() == null`.
  10. *(Minor)* `VmService.estimate` discarded warn-mode `NetworkGuard` warning instead of returning it in `EstimateVmResponse.warnings`.
  11. *(Minor)* `InstanceMetadataDetector` did not set `setInstanceFollowRedirects(false)`.
  12. *(Minor)* `network/package-readme.md` in English; `vm/package-readme.md` `InstanceSpecSelector` description; `README.md` `/v1/local/reset` description & JSON examples; unused `chargeType` in `local-loop.sh`; `status.md` pending update.

---

## Resolution (Commit `1aa066c`)
All 12 findings fixed cleanly with 7 new targeted regression tests (`cloud-provider-adaptor`: `174 → 180` tests; `cachecloud-web`: `42 → 43` tests):
- Added atomic `CloudCredentialDao.updateById` and `!isBlank` decryption guards in `CredentialService` + regression test `updateSwitchAssumeRoleStoredToRuntimeClearsSecretsToNullAndSubsequentUpdateWorks`.
- Replaced `OperationWaitRegistry` `addEntry`/`removeEntry` with atomic `compute`/`computeIfPresent` + cleanup in `onTimeout`/`onError`/`onCompletion` + concurrent test `concurrentAddAndRemoveNeverDropsSurvivingWaiter`.
- Added per-group `groupIdx` to `VmService.buildGroupClientToken` (≤ 64 chars) + `multiSubnetInSameZoneProducesDistinctClientTokensWithin64Chars`.
- Added `CloudVmDao.countActiveByVpc`/`countActiveBySubnet` and injected `CloudVmDao` into `NetworkService` + `deleteVpcAndDeleteSubnetRejectWhenActiveVmsExist`.
- Preserved `null` `instanceType` through `VmService.copyWithDefaults` so `InstanceSpecSelector` runs its full fallback chain + added `EstimateVmResponse.warnings` + `estimateFallsBackToCheapestEligibleWhenSavedAndYamlDefaultsIneligibleAndSurfacesWarnModeWarning`.
- Extended `LaunchRequestValidator.validateZonePlan` for `primarySubnetId` VPC check and `replicaSubnetIds` existence/VPC/zone checks + `validatesReplicaSubnetExistenceAndZoneMatchInZonePlan`.
- Added `zonePlan` to `cachecloud-web` `LaunchSettingVO`/`SaveLaunchSettingRequest` and fixed `CloudVmServiceImpl.applySavedLaunchSettings` + `previewAppliesSavedZonePlanAndDoesNotOverwriteSubnetAcrossZones`.
- Deduplicated `OperationController.parseIds`, defaulted null VPC status to `"Available"` in `OperationPoller`, disabled redirects in `InstanceMetadataDetector`, and updated all docs/scripts.

---

## Round 2 Delta Sign-off (`1b1ad00..1aa066c`)
- **All 12 findings:** Resolved and verified
- **Remaining findings:** 0 Critical · 0 Important · 0 Minor
- **SPEC:** ✅ compliant
- **Ready:** Yes
