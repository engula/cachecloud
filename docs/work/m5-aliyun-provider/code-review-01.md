# Code Review 01 — m5-aliyun-provider (Milestone M5)

**Branch:** `feat/cloud-provider-vm-hosts`  
**Reviewer:** Agent 2 (Independent Read-Only Reviewer, two rounds)

---

## Round 1 (`5b5dc87..65730cc`)
- **Verdict:** `SPEC: ❌ gaps`, `Ready: No`
- **Findings:** 1 Critical, 5 Important, 4 Minor:
  1. *(Critical)* `CloudInitUserData`: `KbdInteractiveAuthentication yes` in `99-cachecloud.conf` breaks `sshd` on OpenSSH < 8.7 (Alibaba Cloud Linux 3, Ubuntu 20.04, RHEL 8, Debian 11).
  2. *(Important)* `AliyunCloudProvider.buildRunInstancesRequest`: passed unsanitized `namePrefix` as ECS `HostName` (fails on `_`, `..`, trailing `.`, or 1-char prefix).
  3. *(Important)* `AliyunCloudProvider.listInstances`: did not chunk `InstanceIds`/`PrivateIpAddresses` to Alibaba Cloud's 100-item limit.
  4. *(Important)* `AssumeRoleTemplateService.buildAliyunTemplate`: missing `ecs:DescribeSecurityGroupAttribute` action and `sts:ExternalId` `Condition` block.
  5. *(Important)* `AliyunCloudProvider.verifyCredential`: `HARD_AUTH_ERROR_PREFIXES` omitted hard `Forbidden.*` auth failures (e.g., `Forbidden.AccessKeyDisabled`).
  6. *(Important)* Unit test coverage gaps across `AliyunCloudProviderTest`, `VmBootstrapServiceTest`, `CloudInitUserDataTest`.
  7. *(Minor #1–#4)* `CloudInitUserData` `groups:` syntax and password newline/trim handling; `AliyunClientFactory` null credential guard & `defaultRoleDurationSeconds` fallback; `AliyunModelMapper` `*6r` ARM64 regex; `RunVmRequest.userData` Base64 Javadoc.

---

## Resolution (Commit `6f6b313`)
All 10 findings resolved with regression tests (`cloud-provider-adaptor`: `195 → 197` tests passing):
- Removed `KbdInteractiveAuthentication yes`, simplified `groups:` to `- <user>`, rejected `\r`/`\n` in passwords without trimming.
- Added `AliyunCloudProvider.sanitizeHostName`, 100-item batching in `listInstances`, `Forbidden.*` hard-auth discrimination (while allowing minimal-policy `NoPermission`/`Forbidden.RAM`/`Forbidden.NoPermission` fallback to `DescribeRegions`), and `ecs:DescribeSecurityGroupAttribute` + `sts:ExternalId` condition in `AssumeRoleTemplateService`.
- Added null credential guard and `defaultRoleDurationSeconds` fallback in `AliyunClientFactory`, generalized `^ecs\.[a-z]+6r\..*$` in `AliyunModelMapper`, documented Base64 contract on `RunVmRequest.userData`, and expanded all 5 unit test suites.

---

## Round 2 Delta Sign-off (`65730cc..6f6b313`)
- **All findings:** Resolved and verified
- **Remaining findings:** 0 Critical · 0 Important · 0 Minor
- **SPEC:** ✅ compliant
- **Ready:** Yes
