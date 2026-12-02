# Independent Code & Security Review — m6-aws-provider-and-production-readiness (Milestone M6)

## Round 1 Review (`bd3ea23..0e34db8`)
- **Reviewer:** Independent Agent 2 (`01af09e0-6405-4390-bd11-542265116192`)
- **Initial Verdict:** `SPEC: ❌ non-compliant`, `SECURITY CHECKLIST: ❌ fail`, `Ready: No`
- **Core §4.2 Security Checklist (Items 1–8):** All passed (zero hardcoded secrets, constant-time HMAC + per-client nonce replay + timestamp-before-nonce + body hash, fresh 96-bit IV AES-256-GCM, parameterized MyBatis SQL, masked VOs & `toString()`, cross-account `externalId` & Aliyun `RUNTIME` guard, SSH import-only + non-overwrite, Java 8 bytecode major 52 & zero `log4j-api`/`netty`/`apache-client`).
- **Findings Raised & Fixed in Commit `5569faf`:**
  1. **Critical #1 (`AwsCloudProvider.queryInstancesBatch`):** Switched from top-level `builder.instanceIds(...)` to `Filter("instance-id", instanceIds)` per Design §3.9/§3.10 so purged `DELETE_VM` instances cannot break batched `OperationPoller` polling; added `ArgumentCaptor` assertion in `AwsCloudProviderTest`.
  2. **Important #2 (Logback throwable & quoted KV masking):** Added `SecretMaskingThrowableConverter` (`%maskedEx` in `logback-spring.xml`) masking throwable & nested cause stacks; added `QUOTED_KV_SECRET_PATTERN` and SigV4 `Signature` + env-var coverage in `SecretMaskingConverter` + regression tests in `SecretMaskingConverterTest`.
  3. **Important #3 (Actuator loopback bind):** Added `management.server.address: 127.0.0.1` to `application-online.yml` + assertion in `StartupValidatorOnlineHardeningTest`.
  4. **Important #4 (`AwsCloudProvider.ensureSecurityGroup` idempotency):** Normalized `-1`/`all` port keys in `ruleKey`, handled `InvalidGroup.Duplicate` on create, and added batch-to-single `InvalidPermission.Duplicate` fallback in `authorizeIngressIdempotently` + unit test.
  5. **Minor #5–#8:** Switched `AwsClientFactory` to `.httpClientBuilder(...)` and guarded `roleSessionDurationSeconds <= 0`; added nested dual-list chunking in `AwsCloudProvider.listInstances`; expanded `/dev/sda1` root device mapping to ubuntu/debian/centos/rocky; fixed `SUCCEEDED` → `SUCCESS` in `provider/aws/package-readme.md`, updated `common/package-readme.md`, and added `@ToString(exclude = "externalId")` on `AssumeRoleTemplateVO`.

## Round 2 Delta & Security Sign-Off (`5569faf`)
- **Reviewer:** Independent Agent 2 (`d8f176d4-e509-43df-bddd-be9c7d06305b`)
- **All 8 Findings:** Verified **Resolved** (0 remaining findings).
- **Test Verification:** `cachecloud-web` 43/43 passed, `cloud-provider-adaptor` 210/210 passed (`BUILD SUCCESS`).
- **Final Verdict:**
  - `SECURITY CHECKLIST: ✅ pass`
  - `SPEC: ✅ compliant`
  - `Ready: Yes`
