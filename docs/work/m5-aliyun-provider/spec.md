# Technical Spec — m5-aliyun-provider (Milestone M5)

**References:**
- `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` §2.4, §3.8, §3.10, §3.14, §3.17, §3.18, §9
- `docs/plans/2026-12-01-milestones.md` §7 (M5.1–M5.6)

## Functional Requirements
- **FR-1 (`AliyunClientFactory`):**
  - Supports `AK_SK` (`type=access_key`), `STS_TOKEN` (`type=sts` + `securityToken`), `ASSUME_ROLE` (`type=ram_role_arn` + `roleArn`, `roleSessionName`, `externalId`, `policy`, `roleSessionExpiration`), and `RUNTIME_IDENTITY` (`new com.aliyun.credentials.Client()`).
  - Rejects `ASSUME_ROLE` with `baseFromRuntime=true` (`CpaException(INVALID_PARAM)`).
  - Caches `ecs20140526.Client` (per region), `vpc20160428.Client` (per region), and `sts20150401.Client` (global) in `CredentialClientRegistry` keyed by `(credentialId, secretKeyHash, scopeKey, clientClass)`.
  - Configures `connectTimeout` / `readTimeout` from `cpa.provider.default-timeout-ms` and leaves `endpoint` unset (uses SDK endpoint resolution rules with `regionId`, or `sts.aliyuncs.com` for STS).
- **FR-2 (`AliyunModelMapper`):**
  - Pure static mapping functions with zero network calls.
  - VM status mapping: `Pending→PENDING`, `Starting→STARTING`, `Running→RUNNING`, `Stopping→STOPPING` (or `TERMINATING` when `action=DELETE_VM`), `Stopped→STOPPED`, missing→`TERMINATED`, other→`UNKNOWN`.
  - Memory conversion: `ceil(memoryMb / 1024.0)` GB (minimum 1 when `memoryMb > 0`).
  - Architecture normalization: `x86_64` / `arm64` from `CpuArchitecture` / `Architecture`, with instance-type family name fallback (e.g. `ecs.g8y.*` / `ecs.c8y.*` / `ecs.r8y.*` → `arm64`, otherwise `x86_64`).
  - CallerIdentity mapping from STS `GetCallerIdentityResponseBody` (`AccountId`, `UserId`/`IdentityType`, `Arn`).
- **FR-3 (`CloudInitUserData` & `VmBootstrapService`):**
  - Generates `#cloud-config` YAML creating group & user `sshUser` with uid/gid `sshUid` (default `cachecloud-open` / `400`), passwordless sudo, sysctl `vm.overcommit_memory=1`, THP disable, and directories `/opt/cachecloud/{conf,data,logs}`, `/tmp/cachecloud`, `/data/redis` owned by `sshUser:sshUser`.
  - `password` mode: sets `ssh_pwauth: true`, `lock_passwd: false`, `chpasswd` (`expire: false`), enables `PasswordAuthentication yes` in `/etc/ssh/sshd_config.d/99-cachecloud.conf` and `/etc/ssh/sshd_config`, restarts `sshd`/`ssh`.
  - `keypair` mode: injects `ssh_authorized_keys: [<publicKey>]` without enabling password authentication.
  - Base64 encodes UTF-8 output; never logged in plaintext (`RunVmRequest.toString` excludes `userData`; `VmBootstrapService.buildSafeRequestJson` never persists `userData`).
- **FR-4 (`AliyunCloudProvider`):**
  - `@Component("aliyunCloudProvider")`, `code() = "aliyun"`, `displayName() = "阿里云 (Alibaba Cloud)"`.
  - Wraps every SDK call catching `TeaException` / `TeaUnretryableException` → `ProviderException(code, errCode, errMsg, reqId, isThrottling(errCode))`.
  - `verifyCredential`: calls STS `GetCallerIdentity`; if STS call fails with minimal-policy STS denial (`NoPermission`, `Forbidden.RAM`, `Forbidden.NoPermission`) or non-auth endpoint issue, falls back to `DescribeRegions` (while immediately rethrowing hard auth failures like `InvalidAccessKeyId*`, `SignatureDoesNotMatch`, `InvalidSecurityToken*`, and other `Forbidden.*` account/key errors such as `Forbidden.AccessKeyDisabled`).
  - `listRegions`, `listZones`, `listInstanceSpecs` (`DescribeAvailableResource(DestinationResource=InstanceType, InstanceChargeType=PostPaid)` when `zoneId != null` + `DescribeInstanceTypes`), `listImages` (`ImageOwnerAlias=system`, `OSType=linux`, optional `osType` filter).
  - `listVpcs`/`createVpc`/`deleteVpc`, `listSubnets`/`createSubnet`/`deleteSubnet` (VSwitch).
  - `ensureSecurityGroup`: idempotent by `(VpcId, SecurityGroupName)`; adds missing ingress rules for SSH (tcp/22), Redis (tcp/6379-65535), and intra-subnet all traffic.
  - `ensureSshKeyPair`: `DescribeKeyPairs` by name; reuses if fingerprint matches (MD5/SHA256 normalized), imports `<keyPairName>` if absent, or imports `<keyPairName>-<fp8>` if name collides with a different key (never overwrites).
  - `runInstances`: sets `RegionId`, `ZoneId`, `VSwitchId`, `SecurityGroupId`, `InstanceType`, `ImageId`, `InstanceChargeType=PostPaid`, `Amount`, `ClientToken`, `InstanceName`, `HostName`, `SystemDisk`, optional `DataDisk`, `InternetMaxBandwidthOut` (when `assignPublicIp`), `UserData` (Base64), `Tag`s, and either `KeyPairName` or a discarded random 24-char `Password` satisfying Alibaba Cloud complexity rules (upper + lower + digit + special).
  - `listInstances`/`getInstance` (handles JSON array `InstanceIds` and tags/IP extraction), `startInstance`, `stopInstance` (`ForceStop`, `StoppedMode=StopCharging`), `rebootInstance`, `deleteInstance` (`Force=true`).

## Non-Functional & Constraints
- Java 8 bytecode & APIs only; zero `log4j-api` reintroduced by Aliyun SDKs; `mvn -B clean package` green on JDK 11 and compatible with JDK 8 CI.
- All unit tests mocked and deterministic (`AliyunClientFactoryTest`, `AliyunModelMapperTest`, `AliyunCloudProviderTest`, `CloudInitUserDataTest`).
- Local Docker/Mock regression (`local-loop.sh`) remains green.
