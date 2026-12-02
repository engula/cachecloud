# Code Review — m3-cachecloud-web-integration (Milestone M3)

**Branch:** `feat/cloud-provider-vm-hosts`  
**Reviewer:** Agent 2 (independent `research` subagents, Round 1 & Round 2)  
**Date:** 2026-12-02

---

## Round 1 (`675517d..87f58e2`)

- **Verdict:** `SPEC: ❌ non-compliant` · `Ready: No`
- **Critical:** 0
- **Important (5):**
  1. `CloudProviderAdaptorClient`: unencoded path segment concatenation & `RestTemplate.exchange(String, ...)` URI-template `{}` hazard → fixed with `uriBuilder(...)`, `requirePathId`/`requirePathSegment` (rejecting `/`, `\`, `?`, `#`, `..`), and `restTemplate.exchange(URI, ...)`.
  2. `CloudVmServiceImpl.registerToHostPool`: `!desc.contains("vmId=" + vmId)` numeric prefix collision (`vmId=1` vs `vmId=11`) → fixed with word-boundary matcher `\\bvmId=<id>\\b`.
  3. `CloudVmProvisionTask` / `CloudVmReleaseTask`: multi-VM mid-loop `ABORT` lost partial progress because `TaskServiceImpl.executeTask` breaks before `updateParam` → fixed with immediate `persistParams()` inside loops and `CLOUD_VM_DELETED_IDS_KEY = "deletedVmIds"`.
  4. `CloudZonePlacementPlanner`: shortfall `required`/`available` math, master-failure hiding replica shortfall, `PREFER_ZONE_SPREAD` role-priority fallback, and empty `replicaZoneIds` cross-zone preference → fixed with `requiredCounts`/`fulfilledCounts` across all slots and ordered fallback priority.
  5. `CloudVmServiceImpl.planDeploy`: SQL `useType` filter dropped `use_type=3` sentinel hosts & missing null check on `req` → fixed with `req == null` 400 guard, `queryUseType = null` when `SENTINEL` needs sentinel zones, and data-node `useType` filtering inside `CloudZonePlacementPlanner`.
- **Minor (6):** preserve `ex.getData()` in controller `GeneralResponse` & `409 VPC_MISMATCH` in `provision`/`submitProvisionTask`; reject null elements in `release` `vmIds`; skip `zoneId` default on `zonePlan`/`zoneSubnets` & truncate `extraDesc` to 255 chars; remove unused `MapUtils` import & guard `showResult` `getVm`; Chinese log line in `MachineManageController.doDelete`; update 3 touched sub-package `package-readme.md` files; add 12 edge-case regression tests (`30 → 42` in `cachecloud-web`).
- **Fix commits:** `9f5cc81`, `5e62683`.

---

## Round 2 Delta Sign-Off (`87f58e2..5e62683`)

- **All 5 Important & 6 Minor findings:** ✅ Verified resolved with regression tests (`cachecloud-web` 42/42, `cloud-provider-adaptor` 136/136, full `mvn -B clean package` + M3.6 E2E Steps 1–8 exit 0).
- **Remaining Critical / Important / Blocking Minor:** None.
- **SPEC:** ✅ compliant
- **Ready:** Yes
