# Technical Spec — m6-aws-provider-and-production-readiness (Milestone M6)

**References:**
- `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` §2.2, §2.4, §3.9, §3.10, §3.14, §3.16, §3.17, §9, §10, §12.1, §12.4
- `docs/plans/2026-12-01-milestones.md` §8 (M6.1–M6.7)

## Functional Requirements
- **FR-1 (`AwsClientFactory`):**
  - Resolves `AwsCredentialsProvider` per `CredentialAuthType`:
    - `AK_SK` → `StaticCredentialsProvider.create(AwsBasicCredentials.create(ak, sk))`
    - `STS_TOKEN` → `StaticCredentialsProvider.create(AwsSessionCredentials.create(ak, sk, token))`
    - `ASSUME_ROLE` → `StsAssumeRoleCredentialsProvider` backed by a base `StsClient` (`cpa.provider.aws.sts-region`, `baseFromRuntime=false` → static AK/SK, `baseFromRuntime=true` → `DefaultCredentialsProvider.create()`), `asyncCredentialUpdateEnabled(true)`, `refreshRequest(AssumeRoleRequest{roleArn, roleSessionName, externalId, durationSeconds, policy})`.
    - `RUNTIME_IDENTITY` → `DefaultCredentialsProvider.create()`.
  - Builds `Ec2Client` per region and `StsClient` in `cpa.provider.aws.sts-region` using `UrlConnectionHttpClient` with `connectionTimeout` & `socketTimeout` from `cpa.provider.default-timeout-ms`.
  - Caches `AwsCredentialsProvider` (when `AutoCloseable`, e.g., `StsAssumeRoleCredentialsProvider`), base `StsClient`, target `StsClient`, and per-region `Ec2Client` in `CredentialClientRegistry` so all are closed on rotation, eviction, or shutdown. Supports transient (`id == null`) credentials cleanly without NPE.
- **FR-2 (`AwsModelMapper`):**
  - Status mapping (`toVmStatus(stateName, action)`): `pending` → `STARTING` when `action == START_VM` else `PENDING`; `running` → `RUNNING`; `stopping` → `STOPPING`; `shutting-down` → `TERMINATING`; `stopped` → `STOPPED`; `terminated` → `TERMINATED`; other/null → `UNKNOWN`.
  - Instance mapping: `cpu = coreCount * threadsPerCore` (if present), `name` from `Name` tag, `placementRole` from `cpa:role` tag, `privateIp`, `publicIp`, `vpcId`, `subnetId`, `zoneId`, `tags`.
  - Spec mapping: `vCpuInfo.defaultVCpus`, `memoryInfo.sizeInMiB`, `arch` (`x86_64`/`arm64`), short family (`m6i.large` → `m6i`), category (`r*/x*/i*/d*` → `memory`, `c*` → `compute`, else `general`).
  - Throttling detection: `RequestLimitExceeded`, `Throttling`, `ThrottlingException`, `TooManyRequestsException`, `RequestThrottled`, `EC2ThrottledException`, or HTTP 429 / 503.
- **FR-3 (`AwsCloudProvider`):**
  - `@Component("awsCloudProvider")`, `code() = "aws"`, `displayName() = "AWS (Amazon Web Services)"`.
  - Wraps SDK calls in `invoke()` catching `AwsServiceException` (`Ec2Exception`/`StsException`) → `ProviderException(code, awsErrorCode, awsErrorMessage, requestId, throttling)` and `SdkClientException` → `ProviderException(code, "SdkClientError", ...)`.
  - `verifyCredential` (`StsClient.getCallerIdentity`), `listRegions` (`describeRegions(allRegions=false)`), `listZones` (`describeAvailabilityZones`), `listInstanceSpecs` (`describeInstanceTypeOfferings` when `zoneId != null` + batched ≤ 100 `describeInstanceTypes`), `listImages` (`describeImages` with configured `cpa.provider.aws.image-owner-ids` + `state=available`).
  - `listVpcs`/`createVpc` (tags `Name`)/`deleteVpc`, `listSubnets`/`createSubnet` (tags `Name`)/`deleteSubnet`, idempotent `ensureSecurityGroup`, idempotent `ensureSshKeyPair` (`describeKeyPairs` → fingerprint compare or `<name>-<fp8>` → `importKeyPair`, never overwriting).
  - `runInstances`: `minCount=maxCount=count`, `clientToken`, `keyName` (when present), `userData` (already Base64-encoded by `CloudInitUserData`, passed verbatim), `blockDeviceMappings` (root EBS + optional `/dev/xvdb` data EBS `deleteOnTermination=true`), `tagSpecifications` (`Name` + request tags), and `networkInterfaces(deviceIndex=0, subnetId, groups, associatePublicIpAddress=true)` INSTEAD OF top-level `subnetId`/`securityGroupIds` when `assignPublicIp=true`.
  - `listInstances` (chunks `instanceIds`/`privateIps` ≤ 100, filters `vpc-id`, `subnet-id`, `availability-zone`, `placementRole`), `getInstance`, `startInstance`, `stopInstance(force)`, `rebootInstance`, `deleteInstance` (`terminateInstances`).
- **FR-4 (Production Hardening — M6.5):**
  - `SecretMaskingConverter` (Logback `MessageConverter`) redacting AWS/Aliyun AK/SK patterns, `X-CPA-Signature`, `accessKeySecret`, `securityToken`, `sshPassword`, `userData`, and `Authorization` values in all log output; wired into `logback-spring.xml` + unit test.
  - `application-online.yml` verified: `server.address=127.0.0.1`, `cpa.network.enforce-mode=strict`, `cpa.docker.enabled=false`, `cpa.mock.enabled=false`.
  - Co-located systemd unit templates under `deploy/systemd/` (`cloud-provider-adaptor.service`, `cachecloud-web.service`) and staging/production runbook in `deploy/README.md`.
  - Unit tests verifying `online` profile refuses `docker.enabled=true` and mismatching home network metadata.
