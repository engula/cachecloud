# Feature brief — m3-cachecloud-web-integration

- **Request:** Integrate `cachecloud-web` with `cloud-provider-adaptor` (Milestone M3: M3.1–M3.7) and verify the full local Docker VM → Redis deployment → release loop.
- **Source:** `docs/plans/2026-12-01-milestones.md` §5 (M3) & `docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md`
- **Size:** L · **Risk:** security-relevant? yes (HMAC client signing, admin login interceptor, SSH login verification) · **Autonomy:** L1
- **Testing decision (`tdd-conventions.md` §9):** Option A — enable JUnit 4 + Mockito unit tests in `cachecloud-web/pom.xml` strictly for the new cloud integration classes (`**/cloud/**/*Test.java`, `**/web/util/HmacSignerTest.java`, `**/CloudVm*Test.java`) with zero new Maven dependencies.
- **In scope:**
  - `CloudAdaptorProperties`, `CloudAdaptorConfig`, `HmacSigner`, `CloudAdaptorException`, `web/vo/cloud/*`, `CloudProviderAdaptorClient`
  - `CloudZonePlacementPlanner`, `CloudVmService` / `CloudVmServiceImpl` (preview, launchSettings proxy, provision, planDeploy, listVms join, ensureRoom, toMachineInfo, registerToHostPool, unregisterFromHostPool, notifyMachineRemoved)
  - `CloudVmProvisionTask`, `CloudVmReleaseTask`, `TaskService` factories, `TaskConstants`
  - `CloudVmManageController` (`/manage/cloudVm/*`), `spring-mvc.xml` interceptor mappings, `MachineManageController.doDelete` hook, profile yml blocks
  - `cpa-dev-repo` Redis binary package + full local end-to-end verification (integration design §12.1 steps 1–8)
  - Package readmes and `AGENTS.md` updates
- **Out of scope:** UI templates (M7), real cloud SDKs (M5/M6), strict network enforcement on adaptor (M4.5).
- **Approvals:** maintainer approved proceeding from M2 → M3 (2026-12-01).
