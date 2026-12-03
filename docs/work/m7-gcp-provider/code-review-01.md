# Independent Code & Security Review — m7-gcp-provider (GCP Support)

## Round 1 Review (`cf68cc7..01876a2`)
- **Reviewer:** Independent Agent 2 (`49c9f54e-3180-4bd3-9322-108420108dbf`)
- **Initial Verdict:** `SPEC: ❌ non-compliant`, `SECURITY CHECKLIST: ❌ fail`, `Ready: No`
- **Findings Raised & Fixed in Commit `74005b4`:**
  - **C1 (GCP regional subnets):** Preserved `slot.zoneId` across `VmService.ResolvedSlot` (`estimate`, `buildSafeRequestJson`, `vm.setZoneId`, `LaunchGroup`, `runReq.setZoneId`, `cpa:zone` tag); rejected blank `effectiveZone` in `LaunchRequestValidator`; made `CreateSubnetRequest.zoneId` optional for GCP and normalized GCP `cloud_subnet.zone_id` to `""` in `NetworkService`.
  - **C2 (`sql/1.1.sql` migration):** Added `cloud-provider-adaptor/sql/1.1.sql` (`1.0.sql` untouched) widening `cloud_credential.access_key_secret` to `TEXT` and `cloud_vm.instance_id` / `cloud_operation.resource_id` to `VARCHAR(128)`; synced design doc §4.2, `spec.md`, `provider/gcp/package-readme.md`, and `README.md`.
  - **I1 (`GcpClientFactory.resolveProjectId`):** Added `quotaProjectId` + injectable GCE metadata server project-id lookup (`Metadata-Flavor: Google`, 1s timeout, never throws) for `RUNTIME_IDENTITY`.
  - **I2 (Static OAuth2 `STS_TOKEN` within 5 min of expiry):** Passed `null` expiration to `AccessToken` (expiry enforced by `CredentialService`) and caught `IllegalStateException` in `GcpComputeClient.resolveAuthHeaders` → `ProviderException`.
  - **I3 (`GcpCloudProvider.runInstances` rollback):** Added best-effort deletion of already-created GCE instances on mid-batch failure.
  - **I4 (`GcpCloudProvider.ensureFirewallRule` 409 merge):** Re-fetches existing firewall rule on `409 alreadyExists` and merges `sourceRanges` before patching.
  - **I5 (`GcpClientFactory.parseServiceAccountCredentials`):** Replaced `ex.getMessage()` with fixed message so raw SA JSON snippets cannot echo.
  - **I6 & M1–M5:** Added regression tests across 7 test suites, removed trailing `\b` on `GCP_OAUTH_TOKEN_PATTERN`, null-guarded `vpcId` in `ensureSecurityGroup`, stripped `\r`/`\n` from `sshPublicKey`, updated Javadocs & touched `package-readme.md` files.

## Round 2 Delta & Security Sign-Off (`74005b4`)
- **Reviewer:** Independent Agent 2 (`84920171-2366-4383-a37d-d9d0c7d0d9ff`)
- **All Round-1 Findings (C1–C2, I1–I6, M1–M5):** Verified **Resolved** (0 remaining findings).
- **Test Verification:** `cloud-provider-adaptor` **224/224**, `cachecloud-web` **43/43** (**267/267 passed**, `BUILD SUCCESS`).
- **Final Verdict:**
  - `SECURITY CHECKLIST: ✅ pass`
  - `SPEC: ✅ compliant`
  - `Ready: Yes`
