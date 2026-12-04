# Cloud Provider Adaptor — Detailed Design (详细设计)

| | |
|---|---|
| Version | 1.0 (reorganized) |
| Date | 2026-12-01 |
| Status | Not implemented — design for review |
| Companion documents | Implementation plan: `docs/plans/2026-12-01-cloud-provider-adaptor-plan.md` · Integration design: `docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md` · Agent workflows: `docs/ai-workflow/` |
| Conventions | Prose in English; **code comments, log messages and user-facing messages in Chinese** (repo convention, `AGENTS.md`). `path:line` references point at the current `main` branch of CacheCloud. |

**Contents**

1. Introduction · 2. Architecture · 3. Package and class design (3.1 tree · 3.2 app/config · 3.3 common · 3.4 security · 3.5 crypto · 3.6 provider SPI & models · 3.7 instance catalog & launch rules · 3.8 aliyun · 3.9 aws · 3.10 provider API & status mapping · 3.11 mock · 3.12 docker local mode · 3.13 credential · 3.14 network · 3.15 vm · 3.16 network reachability guard · 3.17 SSH bootstrap & key pair strategy · 3.18 operations & long polling) · 4. Data design · 5. API design · 6. Key flows · 7. State machines · 8. Key algorithms · 9. Error handling · 10. Security design · 11. Configuration · 12. Deployment & operations · 13. Non-functional design · 14. Test design

---

## 1. Introduction

### 1.1 Purpose
`cloud-provider-adaptor` is a standalone Spring Boot service that gives CacheCloud an HTTP API for everything it needs to turn cloud infrastructure into Redis hosts:

- **Cloud credential management** — Alibaba Cloud and AWS credentials, four authentication types (`AK_SK`, `STS_TOKEN`, `ASSUME_ROLE`, `RUNTIME_IDENTITY`), encrypted at rest, masked in every response, audited.
- **Catalog queries** — region / zone / instance type / image, pass-through to the cloud with a short TTL cache, enriched with zone availability, eligibility and prices.
- **VPC / subnet management** — create, delete, list, adopt existing ones; an idempotent "cachecloud" security group.
- **VM lifecycle management** — create 1–10 VMs, list, get, sync, start, stop, reboot, delete; asynchronous operations with optional long polling; SSH readiness probe; bootstrap of the CacheCloud SSH user.
- **Host-pool write-back** — `REGISTERED` / `REMOVED` flags and delete guards used by `cachecloud-web`.

### 1.2 Scope
In scope: the five bullets above, an in-memory mock provider, and a Docker-backed local dev mode (containers acting as VMs). Out of scope for v1: prepaid/reserved billing, spot, disk resize, snapshots/images, elastic IPs as resources, full security-group management, k8s pods, webhooks to `cachecloud-web`, HA of the adaptor itself, KMS/Vault (interface kept pluggable), UI.

### 1.3 Terms

| Term | Meaning |
|---|---|
| Adaptor / CPA | `cloud-provider-adaptor`, this sub-project |
| SPI | `CloudProvider` service-provider interface; one implementation per backend (`aliyun`, `aws`, `mock`, `docker`) |
| Normalized model | Provider-neutral DTO (`VmInstance`, `Vpc`, `InstanceSpec`, …) exposed by the SPI |
| Operation | One asynchronous cloud call tracked in `cloud_operation` (`CREATE_VM`, `STOP_VM`, …) |
| Poller | `OperationPoller`, the in-process scheduler that drives operations to completion |
| AK/SK | Long-lived access key id / secret |
| STS token | Temporary access key + secret + security (session) token + expiration, issued by a Security Token Service |
| Auth type | `cloud_credential.auth_type`: `AK_SK`, `STS_TOKEN`, `ASSUME_ROLE`, `RUNTIME_IDENTITY` |
| Bootstrap | cloud-init user-data + security group + key pair binding that make a fresh VM usable by CacheCloud SSH |
| Home VPC | The VPC/region the CacheCloud ops host lives in — the only place production may create VMs |
| Host pool | CacheCloud's `machine_info` table (owned by `cachecloud-web`, never by the adaptor) |

### 1.4 References and provenance

| Source | What this design takes from it |
|---|---|
| AWS STS `AssumeRole` (https://docs.aws.amazon.com/STS/latest/APIReference/API_AssumeRole.html), AWS SDK for Java 2.x credentials (https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials.html) | temporary credential model; `StsAssumeRoleCredentialsProvider`, `AwsSessionCredentials`, `DefaultCredentialsProvider` |
| Alibaba Cloud `credentials-java` (https://github.com/aliyun/credentials-java) | `Config.type` = `access_key` / `sts` / `ram_role_arn` / default chain; consumed by the OpenAPI SDK via `teaopenapi.models.Config.setCredential` |
| `~/ws/engula_serverless_controller` — `src/aws/AwsCaller.groovy`, `src/ctrl/byoc/CredentialCtrl.groovy`, `src/model/json/ByocCredential.groovy` | BYOC credential model (AK/SK or cross-account AssumeRole with ExternalId), per-credential/per-region client cache with an explicit evict endpoint, verify-on-create, AK/ARN masking, trust-policy template endpoint, audit events. **Not** taken: its reversible char-shift secret "encoding" (AES-256-GCM instead) and shelling out to the `aws` CLI |
| `~/ws/cloud-redis-manager` — `docs/design/07-host-pool-provisioning.md` §3, `08-redis-create.md` §3, `01-foundation.md` §7, `04-job-engine.md`; code `center/lib/hosts/adapters/{types,local,gcp}.ts`, `launchdefaults.ts`, `redis/{placement,nodes,service,cluster}.ts`, `cost.ts`, `launch.ts` | docker-backed dev adapter behind the same VM-lifecycle interface (§3.12); instance-type rules — vCPU floor, preselection defaults validated against live lists, resolution chain, "every problem reported", static price table (§3.7); **per-role zone & subnet plan (`ZonePlan`: primary/replica zones + matching per-zone subnets) and zone/role-labeled VM affinity** (§3.7, integration design §5.4); long-poll with an in-process wake hook (§3.18) |
| CacheCloud repository facts | `AGENTS.md`, `web/controller/MachineManageController.java`, `resources/mapper/MachineDao.xml`, `ssh/{SSHClient,SSHSessionPooledObjectFactory}.java`, `redis/impl/RedisConfigTemplateServiceImpl.java`, `task/package-readme.md` |

---

## 2. Architecture

### 2.1 System context

```mermaid
flowchart LR
  subgraph HOST["CacheCloud ops host (one VM inside the home VPC)"]
    CCW["cachecloud-web\n:8080 / actuator :8888"]
    OPS["ops scripts (on the host / ssh tunnel)"]
  end
  subgraph CPA["cloud-provider-adaptor process"]
    API["REST layer\n/v1/**"]
    APP["Application layer\nCredential / Network / Vm / Operation services"]
    SPI["Provider layer\nCloudProvider SPI + registries"]
    ALI["aliyun"]
    AWS["aws"]
    MOCK["mock (in-memory)"]
    DOCK["docker (local dev)"]
    POLL["OperationPoller\n@Scheduled"]
  end
  DB[("MySQL\ncloud_provider_adaptor")]
  CLOUD["Alibaba Cloud / AWS\nECS·VPC·STS / EC2·VPC·STS"]
  DK[("local Docker engine\n+ cpa-devnet bridge")]

  CCW -- "HTTP + JSON + HMAC-SHA256 (loopback)" --> API
  OPS -- "HTTP + JSON + HMAC-SHA256" --> API
  API --> APP --> SPI
  APP --> DB
  POLL --> APP
  SPI --> ALI --> CLOUD
  SPI --> AWS --> CLOUD
  SPI --> MOCK
  SPI --> DOCK --> DK
```

- Callers are `cachecloud-web` (plan phase 10) and operators. The adaptor **never calls back** into `cachecloud-web`; callers poll or long-poll operations (§3.18).
- One MySQL schema, `cloud_provider_adaptor`, owned exclusively by the adaptor; it never touches `cachecloud_open`.
- Both cloud SDKs are isolated behind the SPI: nothing outside `provider.aliyun` / `provider.aws` imports SDK types, and nothing outside `provider.docker` knows about Docker.

### 2.2 Runtime and deployment topology

| Aspect | Design |
|---|---|
| Process | single JVM, executable jar (`spring-boot-maven-plugin` `executable=true`); Java 8 runtime (CI compiles on 1.8), Java 11 for local builds |
| Placement | **co-located with `cachecloud-web` on one VM** (the "CacheCloud ops host", §3.16 and §12.1): one network location, one egress IP, loopback calls |
| Ports | application `8081`, actuator `8889` (separate Tomcat, firewalled); `server.address=127.0.0.1` in `online`, `0.0.0.0` in `local` |
| Scheduling | `@EnableScheduling` + single-thread `ThreadPoolTaskScheduler`; `OperationPoller` every `cpa.operation.poll-interval-ms` (10 s; 2 s in docker mode) |
| HTTP clients | SDK built-ins: Alibaba Tea (okhttp), AWS `url-connection-client`; timeouts `cpa.provider.default-timeout-ms` |
| Persistence | HikariCP (max 5) → MySQL 8; MyBatis autoconfig (`mapper-locations=classpath:mapper/*.xml`, `@MapperScan("com.sohu.cache.cloud.*.dao")`) |
| Concurrency | Tomcat pool for requests (long polls do not hold a thread — `DeferredResult`); one scheduler thread for the poller; SDK clients cached per credential (+region) and thread-safe |
| Startup | `StartupValidator` fails fast on missing/invalid secrets, docker mode on non-local profiles, and (in `strict` mode) a missing or mismatching home network; `CredentialClientRegistry` closes SDK providers on shutdown |
| Failure isolation | an adaptor outage only disables cloud-VM provisioning/release; `cachecloud-web`'s existing Redis management is unaffected |

### 2.3 Logical layers

```mermaid
flowchart TB
  L1["API layer — @RestController, ApiResponse, GlobalExceptionHandler, HmacAuthFilter, RequestIdFilter"]
  L2["Application layer — CredentialService, NetworkService, VmService, OperationService, MetadataService, InstanceCatalogService, SshKeyPairService, NetworkGuard, OperationPoller"]
  L3["Provider layer — CloudProvider SPI, CloudProviderRegistry, CredentialClientRegistry, ProviderException, normalized models, launch rules (pure)"]
  L4["Provider adapters — aliyun · aws · mock · docker (each with its client factory / engine and model mapper)"]
  L5["Infrastructure — CredentialCipher, SecretFingerprint, MyBatis DAOs, SshProbe, HmacSigner, NonceCache, InstanceMetadataDetector"]
  L1 --> L2 --> L3 --> L4
  L2 --> L5
  L4 --> SDK["official SDKs / docker CLI"]
```

Dependency rule: upper layers depend on lower ones only. `CredentialCipher` is used by the application layer, never by controllers. SDK types never cross the L3/L4 boundary. Decision logic that matters (launch rules, network guard, key-pair name resolution, IP allocation) lives in pure functions so it is unit-testable without clouds.

### 2.4 Technology choices

| Choice | Reason |
|---|---|
| Java 8 / Spring Boot 2.2.9 / Maven / MyBatis | "same language/framework" as `cachecloud-web`; CI builds on JDK 1.8 |
| MyBatis **autoconfig** instead of the XML wiring `cachecloud-web` uses | new module, no legacy; same framework, less boilerplate |
| Alibaba Cloud OpenAPI SDK v2 (`ecs20140526`, `vpc20160428`, `credentials-java`) and AWS SDK v2 (`ec2`, `sts`, `url-connection-client`) | official, Java-8 compatible, both support all four auth types; AWS SDK v1 is end-of-support |
| Asynchronous operations table + poller, optional long polling, no webhooks | both clouds are poll-based; keeps the adaptor stateless toward callers and fits the request/response HMAC channel |
| Docker CLI via `ProcessBuilder` for the local mode | no extra dependency; honors `DOCKER_HOST`/contexts; works with Docker Desktop, colima, podman |
| AES-256-GCM for secrets at rest | authenticated encryption with per-record IV; `cachecloud-web`'s `AESCoder` (ECB) is not suitable for cloud credentials |
| HMAC-SHA256 request signing | decided in kickoff; mirrors the clouds' own signing model; no session state on the server |
| JUnit 4 + Mockito, enabled in this module only | pure-logic components are cheap to test; the repo-wide `skipTests` is untouched |

---

## 3. Package and class design

### 3.1 Package tree

```
com.sohu.cache.cloud
├── CloudProviderAdaptorApplication        @SpringBootApplication @MapperScan @EnableScheduling
├── common/        ApiResponse, ErrorCode, CpaException, PageResult, GlobalExceptionHandler, RequestIdFilter
├── config/        CpaProperties, VmRules, StartupValidator, SwaggerConfig, SchedulingConfig
├── security/      HmacSigner, NonceCache, CachedBodyRequestWrapper, HmacAuthFilter, ClientKey
├── crypto/        CredentialCipher, AesGcmCredentialCipher, SecretFingerprint
├── provider/
│   ├── CredentialAuthType, CloudProvider, CloudProviderRegistry, CredentialClientRegistry,
│   │   ProviderException, CallerIdentity, MetadataService, MetadataController, CloudInitUserData,
│   │   InstanceCatalogService, InstanceSpecSelector, LaunchRequestValidator, ZonePlanner, PriceTable
│   ├── model/     CloudCredential, Region, Zone, InstanceSpec, Image, Vpc, Subnet, VmInstance,
│   │              RunVmRequest, VmFilter, SecurityGroupSpec, SshKeyPairRef, VmStatus
│   ├── aliyun/    AliyunCloudProvider, AliyunClientFactory, AliyunModelMapper
│   ├── aws/       AwsCloudProvider, AwsClientFactory, AwsModelMapper
│   ├── mock/      MockCloudProvider
│   └── docker/    DockerCloudProvider, DockerEngine, DockerCliEngine, FakeDockerEngine (test),
│                  DockerBootstrap, DockerModelMapper, IpAllocator, LocalController
├── credential/    CredentialService, AuditLogService, AssumeRoleTemplateService, CredentialController,
│                  dto/*, entity/CloudCredential, CloudAuditLog, dao/CloudCredentialDao, CloudAuditLogDao
├── network/       NetworkService, VpcController, SubnetController, entity/CloudVpc, CloudSubnet, dao/*
├── vm/            VmService, VmBootstrapService, SshKeyPairService, SshProbe, NetworkGuard,
│                  InstanceMetadataDetector, LaunchSettingService, LaunchSettingController,
│                  VmController, entity/CloudVm, CloudLaunchSetting, dao/CloudVmDao, CloudLaunchSettingDao
└── operation/     OperationService, OperationPoller, OperationWaitRegistry, OperationController,
                   OperationAction, entity/CloudOperation, dao/CloudOperationDao
resources/         application*.yml, logback-spring.xml, mapper/*.xml, price-table.json
sql/1.0.sql        script/cpa-curl.sh
docker/            dev-vm/Dockerfile + entrypoint.sh, docker-compose.yml, repo/ (bind mount), README.md
```
Every package gets a `package-readme.md` (repo convention).

### 3.2 Application and configuration

| Class | Responsibility | Key points |
|---|---|---|
| `CloudProviderAdaptorApplication` | bootstraps Spring Boot | `@SpringBootApplication`, `@MapperScan("com.sohu.cache.cloud.*.dao")`, `@EnableScheduling`; banner mode `LOG` like `ApplicationStarter` |
| `CpaProperties` | typed view of all `cpa.*` properties (§11) | `@ConfigurationProperties("cpa")`; nested groups `Security`, `Credential`, `Provider` (+`Aws`), `Operation`, `Vm`, `Network` (+`Home`), `Bootstrap`, `Mock`, `Docker` |
| `VmRules` | config view consumed by the pure launch rules | `minVcpu`, `allowArm64`, `allowedFamilies(provider)` (empty = allow all), `defaultInstanceType(provider)`, disk bounds |
| `StartupValidator` | fail-fast checks, `ApplicationRunner` | encrypt key decodes to 32 bytes; ≥1 client; bootstrap password or public key per `sshMode`; `aws.defaultRegion`/`aws.stsRegion` set; docker mode only on `local*` profiles; in `strict` network mode a complete home network that matches the detected instance metadata (§3.16); logs property **names** only, never values |
| `SwaggerConfig` | springfox Docket for `/v1/**` | same springfox 2.9.2 the web module uses; `X-CPA-*` headers declared for try-out |
| `SchedulingConfig` | `ThreadPoolTaskScheduler`, pool size 1, thread name `cpa-poller-` | single thread ⇒ no intra-JVM locking in the poller |

### 3.3 `common`

| Class | Responsibility | Key members |
|---|---|---|
| `ApiResponse<T>` | response envelope | `boolean success; String code; String message; T data; String requestId;` factories `ok(data)`, `accepted(data)` |
| `ErrorCode` | machine-readable codes with HTTP status | `OK(200)` (async endpoints return HTTP 202 with code `OK`), `INVALID_PARAM(400)`, `UNAUTHORIZED(401)`, `FORBIDDEN(403)`, `NOT_FOUND(404)`, `METHOD_NOT_ALLOWED(405)`, `NOT_ACCEPTABLE(406)`, `UNSUPPORTED_MEDIA_TYPE(415)`, `CONFLICT(409)`, `CREDENTIAL_EXPIRED(409)`, `CREDENTIAL_EXPIRING(409)`, `VPC_MISMATCH(409)`, `PROVIDER_ERROR(422)`, `INTERNAL_ERROR(500)` |
| `CpaException` | application exception | `ErrorCode code; String message; Object data;` thrown by services, translated by the handler |
| `PageResult<T>` | `total, page, size, items` | |
| `GlobalExceptionHandler` | `@RestControllerAdvice` | validation → 400 with the full problem list; malformed JSON → 400; `CpaException` → its code; `ProviderException` → 422 payload; Spring 的客户端错误异常（405/406/415 等）保持其 4xx 状态码，不落入兜底 500；`NoHandlerFoundException` → 404 信封（容器级错误经 `ApiErrorAttributes` 统一信封）；anything else → 500 with `requestId` (message logged, not echoed) |
| `RequestIdFilter` | assigns `X-Request-Id` (UUID) to MDC + response header | runs after `HmacAuthFilter`; puts `cpa.client` into MDC as `cpaClient` |

### 3.4 `security`

| Class | Responsibility | Key members |
|---|---|---|
| `HmacSigner` | pure signing functions | `stringToSign(method, path, timestamp, nonce, bodySha256Hex)`; `sign(secret, stringToSign)` → Base64(HMAC-SHA256); `verify(secret, expectedSig, stringToSign)` with `MessageDigest.isEqual` on decoded bytes; `sha256Hex(byte[])` |
| `NonceCache` | replay protection | Guava `Cache` keyed `accessKey:nonce`, `expireAfterWrite = 2 × clockSkew`; `putIfAbsent(accessKey, nonce)` |
| `CachedBodyRequestWrapper` | reads the body once | `byte[] getBody()`; `getInputStream()`/`getReader()` serve fresh streams over the cached bytes; 1 MiB cap → 413 |
| `ClientKey` | configured caller | `accessKey`, `secretKey`, `name`; `toString` masks the secret |
| `HmacAuthFilter` | `OncePerRequestFilter`, order `HIGHEST_PRECEDENCE + 10` | bypass list `/actuator/**`, `/v2/api-docs`, `/swagger-ui.html`, `/webjars/**`, `/error`; verification order known key → timestamp window → nonce → signature (constant time); sets request attribute `cpa.client`; optional CIDR allow-list (403). Registered through `FilterRegistrationBean` |

Failures return `401 {"code":"UNAUTHORIZED","message":"<reason>"}` with `<reason>` ∈ `missing headers` · `unknown access key` · `timestamp expired` · `nonce reused` · `bad signature`. The signing algorithm itself is specified in §5.2.

### 3.5 `crypto`

| Class | Responsibility | Key members |
|---|---|---|
| `CredentialCipher` | interface (pluggable for KMS/Vault later) | `String encrypt(String plain)`, `String decrypt(String stored)` |
| `AesGcmCredentialCipher` | AES-256-GCM | key = Base64-decoded `cpa.credential.encrypt-key` (32 bytes); `encrypt` → `v1:` + Base64(iv ‖ ciphertext ‖ tag) with a fresh 12-byte IV; `decrypt` validates the prefix and uses `GCMParameterSpec(128, iv)`; `AEADBadTagException` → `CpaException(INVALID_PARAM, "密文损坏")` |
| `SecretFingerprint` | non-reversible duplicate detector | `of(providerCode, authType, discriminator)` = hex(HMAC-SHA256(masterKey, `provider|authType|discriminator`)), where `discriminator` is `accessKeyId` for `AK_SK`/`STS_TOKEN`, `roleArn` for `ASSUME_ROLE` (so multiple roles sharing one base AK do not collide), and `"runtime"` for `RUNTIME_IDENTITY` (at most one per provider) |

### 3.6 `provider` — SPI, models, registries

```java
public enum CredentialAuthType { AK_SK, STS_TOKEN, ASSUME_ROLE, RUNTIME_IDENTITY }

/** 解密后的内存态凭证: 仅在发起云API调用前由CredentialService构造, toString对全部敏感字段脱敏 */
@Data
public class CloudCredential {
    private Long id;
    private String providerCode;
    private CredentialAuthType authType;
    private String accessKeyId;          // AK_SK / STS_TOKEN / ASSUME_ROLE(STORED)
    private String accessKeySecret;
    private String securityToken;        // STS_TOKEN
    private Date tokenExpiration;        // STS_TOKEN
    private String roleArn;              // ASSUME_ROLE
    private String roleSessionName;
    private String externalId;
    private Integer roleSessionDurationSeconds;
    private String sessionPolicyJson;
    private boolean baseFromRuntime;     // ASSUME_ROLE: true = 使用运行时身份
}

/** 云厂商统一SPI: 每个后端一个实现, 由CloudProviderRegistry按code分发; 只传归一化模型, 不暴露SDK类型 */
public interface CloudProvider {
    String code();
    CallerIdentity verifyCredential(CloudCredential c);                       // 云上 GetCallerIdentity, 失败抛 ProviderException
    List<Region> listRegions(CloudCredential c);
    List<Zone> listZones(CloudCredential c, String regionId);
    List<InstanceSpec> listInstanceSpecs(CloudCredential c, String regionId, String zoneId);
    List<Image> listImages(CloudCredential c, String regionId, String osType);

    List<Vpc> listVpcs(CloudCredential c, String regionId, Collection<String> vpcIds);
    String createVpc(CloudCredential c, String regionId, String name, String cidr, String description);
    void deleteVpc(CloudCredential c, String regionId, String vpcId);
    List<Subnet> listSubnets(CloudCredential c, String regionId, String vpcId, String zoneId);
    String createSubnet(CloudCredential c, String regionId, String zoneId, String vpcId, String name, String cidr);
    void deleteSubnet(CloudCredential c, String regionId, String subnetId);
    String ensureSecurityGroup(CloudCredential c, String regionId, String vpcId, SecurityGroupSpec spec);   // 幂等
    /** 确保CacheCloud公钥以密钥对形式存在于该区域(幂等): 缺失则导入; 指纹不同则改用带指纹后缀的新名称, 绝不覆盖已有密钥对 */
    SshKeyPairRef ensureSshKeyPair(CloudCredential c, String regionId, String keyPairName, String publicKeyBody);

    List<VmInstance> listInstances(CloudCredential c, String regionId, VmFilter filter);   // ids / privateIps / vpcId / subnetId
    VmInstance getInstance(CloudCredential c, String regionId, String instanceId);         // 已释放返回 null
    List<String> runInstances(CloudCredential c, RunVmRequest req, String clientToken);    // 同步部分, 返回实例ID
    void startInstance(CloudCredential c, String regionId, String instanceId);
    void stopInstance(CloudCredential c, String regionId, String instanceId, boolean force);
    void rebootInstance(CloudCredential c, String regionId, String instanceId, boolean force);
    void deleteInstance(CloudCredential c, String regionId, String instanceId, boolean releaseDisks, boolean force);
}
```
`deleteInstance` 的 `releaseDisks=false` 表示保留系统盘/数据盘（AWS：终止前清除卷的 `deleteOnTermination`；GCP：终止前置 `autoDelete=false`；Aliyun：`DeleteWithDisks=false`；Docker/mock 无盘，忽略该参数）；`force` 仅 Aliyun 有对应语义（`Force`），AWS/GCP 无强制销毁能力，忽略并记录。

**Normalized models** (`provider.model`, all `@Data`)

| Model | Fields / rules |
|---|---|
| `Region` / `Zone` | `regionId, regionName` / `zoneId, zoneName, regionId` |
| `InstanceSpec` | see §3.7 |
| `Image` | `imageId, imageName, osType, osVersion, arch` (`x86_64` / `arm64`)，`rootDeviceName`（AWS AMI 的 `RootDeviceName`，用于根卷映射，§15） |
| `Vpc` / `Subnet` | `vpcId, name, cidrBlock, isDefault, status` / `subnetId, vpcId, zoneId, name, cidrBlock, availableIpCount` |
| `VmInstance` | `instanceId, name, instanceType, imageId, vpcId, subnetId, zoneId, privateIp, publicIp, status: VmStatus, cpu, memoryGb, diskGb, osType, chargeType, placementRole, tags` |
| `RunVmRequest` | `zoneId` (single zone per provider call — `VmService` splits multi-zone batches by `(zoneId, subnetId, placementRole)`), `instanceType` (**nullable** → `InstanceSpecSelector`), `imageId` (id or name), `vpcId, subnetId` (must belong to `zoneId`), `securityGroupId, count, namePrefix, systemDiskGb, dataDiskGb, assignPublicIp, userData (plain), sshKeyPairName, chargeType, placementRole (PRIMARY\|REPLICA\|SENTINEL\|ANY), Map<String,String> tags, osType, `rootDeviceName`（可选，AWS 根盘设备名；为空时由云厂商从镜像元数据解析，§15） |
| `VmFilter` | `instanceIds, privateIps, vpcId, subnetId, zoneId, placementRole` — at least one; providers AND them；`action`（可选，`OperationAction`）供状态归一化区分 START/DELETE 语义（§15） |
| `SecurityGroupSpec` | `name, sshCidrs, redisCidrs, intraCidrs`（子网网段列表，每个网段一条子网内互访规则，§3.17、§15） |
| `SshKeyPairRef` | `name, fingerprint, imported (bool)` |
| `VmStatus` | `PENDING, STARTING, RUNNING, REBOOTING, STOPPING, STOPPED, TERMINATING, TERMINATED, UNKNOWN`; `isTerminal()` = RUNNING/STOPPED/TERMINATED/UNKNOWN |
| `CallerIdentity` | `accountId, userId, arn` |

**Registries and shared services**

| Class | Responsibility | Key members / rules |
|---|---|---|
| `CloudProviderRegistry` | `Map<code, CloudProvider>` built from beans | `get(code)` → `CpaException(INVALID_PARAM, "不支持的云厂商")` when missing; `codes()` |
| `CredentialClientRegistry` | cache of SDK clients / credential providers | `get(credentialId, cacheKey, type, loader)`; `evict(credentialId)`; `evictAll()` on `@PreDestroy` closing tracked `AutoCloseable`s; `cacheKey = sha256Hex(authType|ak|sk|token|roleArn|externalId|duration|policy|baseSource)` ⇒ any rotation is a new key |
| `ProviderException` | cloud API failure | `providerCode, providerErrorCode, providerMessage, providerRequestId, httpStatusHint`; `isThrottling()` |
| `MetadataService` | regions/zones/specs/images with TTL cache | Guava `LoadingCache`, `expireAfterWrite = cpa.provider.metadata-cache-minutes`; key = `credentialId|authType-hash|regionId|zoneId|osType`; `invalidate(credentialId)` on update/reset |
| `MetadataController` | `GET /v1/providers`, `/v1/credentials/{id}/regions`, `…/zones`, `…/specs`, `…/images` | `…/specs` returns `InstanceSpecVO` incl. `eligible`, `ineligibleReason`, price fields |
| `CloudInitUserData` | renders the cloud-init document | `render(Bootstrap cfg, boolean keypairMode)` via `String.replace` of `{{SSH_USER}}`, `{{SSH_UID}}`, `{{SSH_PASSWORD}}`, `{{SSH_PUBLIC_KEY}}`; strips the unused block; `toBase64()`; never logged (document in §3.17) |

### 3.7 Instance catalog and launch rules

*What can be launched where, and who decides.* Ported from `cloud-redis-manager` (provenance in §1.4); CacheCloud adds one rule of its own — its Redis builds are prebuilt x86_64, so arm64 is opt-in.

| Reference concept | Here | Adaptation |
|---|---|---|
| `InstanceTypeOption {name, vcpu, memoryMb, arch}` | `InstanceSpec` | `memoryMb` is the source of truth; `memoryGb = ceil(memoryMb/1024)` because `machine_info.mem` is whole GB; adds `family`, `category`, `availableInZone`, `eligible`, `ineligibleReason`, prices |
| `listInstanceTypes(region)` | `CloudProvider.listInstanceSpecs(cred, region, zoneId)` | Alibaba Cloud / AWS types differ **per zone** (stock-outs) ⇒ catalog per zone (`DescribeAvailableResource` / `describeInstanceTypeOfferings`); docker provider: canned specs incl. one below-floor and one arm64 entry so the guards are exercised locally |
| arch from API or name prefix | `InstanceSpec.arch`, `Image.arch` | API fields first (AWS `processorInfo.supportedArchitectures`, `describeImages.architecture`; Alibaba Cloud `CpuArchitecture`, `DescribeImages.Architecture` — verify at implementation), name-prefix fallback (AWS `*.g`/`*g.*` families; Alibaba Cloud `ecs.*8y` / `*6r`) |
| `launch_min_vcpu` floor (default 2) | `cpa.vm.min-vcpu` | below-floor specs are `ineligible` (`BELOW_FLOOR`) and refused at create |
| — (CacheCloud-specific) | `cpa.vm.allow-arm64` (default **false**) | `ARCH_NOT_ALLOWED` until an operator opts in and the resource repository ships arm builds |
| — (production guardrail) | `cpa.vm.allowed-families.<provider>` (default empty = allow all) | optional family allowlist (e.g. `r7,g7` / `r6i,m6i`) to filter out GPU/FPGA/burstable types; non-matching specs get `ineligibleReason = FAMILY_NOT_ALLOWED` |
| `project_launch_setting` = persisted preselections validated on save against live lists | **`cloud_launch_setting`** table + `GET/PUT /v1/launch-settings` (`LaunchSettingService`, keyed by `(credential_id, region_id, role_scope)` where `role_scope` ∈ `DEFAULT \| DATA \| SENTINEL`), falling back to caller/adaptor YAML defaults | runtime-editable without restart; save-time validation against the live catalog prevents stale/unknown defaults; separate defaults for data nodes (`PRIMARY`/`REPLICA` → `DATA`) vs lightweight `SENTINEL` VMs |
| `resolveInstanceTypeOption` chain | `InstanceSpecSelector` (pure) | `requested → role_scope setting → DEFAULT setting → caller/adaptor YAML default → first eligible → null`; eligible = `availableInZone && cpu ≥ min-vcpu && arch allowed && family allowed`; cheapest by `(cpu, memoryMb, name)` |
| `validateLaunchDefaults` reports **every** problem | `LaunchRequestValidator` (pure) | one 400 `INVALID_PARAM` with the full list |
| `assignSlotZones` / `assignSlotSubnets` / `ZonePlanInput` (`placement.ts`, `08-redis-create.md` §3) | `ZonePlanner` + `ZonePlan` + `VmPlacementSlot` (pure) | supports both **per-role primary/replica zone-subnet placement** (`primaryZoneId`/`primarySubnetId`, `replicaZoneIds[]`/`replicaSubnetIds[]`, `replicasPerPrimary`, `affinityMode`) and simple `zoneSubnets[]` round-robin; every slot carries `(slotIndex, placementRole, shardIndex, zoneId, subnetId)`; `runInstances` runs once per `(zoneId, subnetId, placementRole)` group so each cloud call uses the zone's matching subnet and attaches `cpa:zone` / `cpa:role` tags |
| disk sanity 10–1024 GB | `cpa.vm.min-disk-gb` / `max-disk-gb` (10 / 2048) | provider limits surface as `PROVIDER_ERROR` |
| static price table, unknown → null | `PriceTable` (pure) from `cpa.price-table-file` | `hourlyPrice`, `monthlyCost` (× 730), `projectedMonthlyCost(count)`; `currency`（价格表声明的币种，随 `POST /v1/prices/reload` 一并返回）; no live pricing API |
| `onAccepted` / `onCreated` durable identity | already inherent | `cloud_vm` rows exist before `runInstances`; `instance_id` back-filled right after acceptance |
| UI `<option disabled>` | API exposes `eligible` / `ineligibleReason` | rendered by the future `cachecloud-web` UI (integration design §13) |

Not ported: volume types, SSH keypair import-per-project (we import one global key, §3.17), GCP-specific machine-type listing.

```java
/** 实例规格: 来源为云厂商规格接口, 按可用区过滤后带资格标记 */
@Data public class InstanceSpec {
    private String instanceType;      // "ecs.g7.large" | "m6i.large" | "dev-2vcpu-4gb"
    private int cpu;                  // vCPU
    private int memoryMb;             // 精确值
    private int memoryGb;             // ceil(memoryMb / 1024) → machine_info.mem
    private String arch;              // x86_64 | arm64
    private String family;            // "g7" | "m6i" | "dev"
    private String category;          // general | memory | compute | burstable | local (best effort)
    private boolean availableInZone;
    private boolean eligible;         // availableInZone && cpu >= min-vcpu && arch allowed && family allowed
    private String ineligibleReason;  // BELOW_FLOOR | ARCH_NOT_ALLOWED | FAMILY_NOT_ALLOWED | NOT_AVAILABLE_IN_ZONE
    private Double hourlyPrice;       // null = 价格未知
    private Double monthlyEstimate;   // hourlyPrice * 730
}
```

| Class | Responsibility | Key members |
|---|---|---|
| `InstanceCatalogService` | specs for (credential, region, zone) with availability, eligibility, prices; TTL cache | `list(c, regionId, zoneId)`, `find(c, region, zone, type)`; sorted by `(cpu, memoryMb, instanceType)` |
| `InstanceSpecSelector` | pure resolution chain | `select(catalog, requested, defaultType, rules)` → `{ok, spec}` or `{ok:false, message}`; unknown → `"不支持的实例规格: <name>"`; nothing eligible → `"该可用区没有满足条件的实例规格 (vCPU≥N)"` |
| `LaunchRequestValidator` | collects every problem | `validate(CreateVmRequest, catalogByZone, images, subnetsById, rules)` and `validateLaunchDefaults(SaveLaunchSettingRequest, catalogByZone, images, subnetsById, rules)` → `List<String>` (Chinese): count 1–10, `chargeType=PostPaid`, every planned subnet ∈ `vpcId` **and** `subnet.zoneId == slot.zoneId` (mirrors `cloud-redis-manager`'s `validateRegionAndZonePlan`), zones valid in `regionId`, type eligible in every planned zone (floor, arch, `allowedFamilies`), `zonePlan` anti-affinity check (`STRICT_ROLE_ZONE` / `ANTI_AFFINITY` requires `replicaZoneIds` disjoint from `primaryZoneId` when ≥ 2 zones are configured), image by id **or** name, image arch == spec arch, disk bounds, credential expiry, `namePrefix` charset/length |
| `LaunchSettingService` | runtime-editable launch defaults (per credential, region, role scope) | `get(credentialId, regionId, roleScope)` (returns saved settings + effective merged defaults + `VmRules` options); `save(req, client)` validates every non-null field via `validateLaunchDefaults` against the live catalog (400 with all problems on failure — never persists a stale/unknown value), upserts `cloud_launch_setting`, writes `cloud_audit_log` (`LAUNCH_SETTING` / `UPDATE`). Role scope maps `PRIMARY`/`REPLICA` → `DATA`, `SENTINEL` → `SENTINEL`, fallback `DEFAULT` → YAML |
| `ZonePlanner` | pure | `planSlots(count, zonePlan, fallbackZoneId, fallbackSubnetId, zoneSubnets, defaultZone)` → `List<VmPlacementSlot { slotIndex, placementRole, shardIndex, zoneId, subnetId }>`; with `zonePlan` interleaves `[PRIMARY(shard s), REPLICA_0(shard s), …]` pinning primaries to `(primaryZoneId, primarySubnetId)` and replica `r` to `(replicaZoneIds[r % len], replicaSubnetIds[r % len])`; without `zonePlan` round-robins across `zoneSubnets` (default zone first) with `placementRole` from request (default `ANY`) |
| `PriceTable` | pure | `parse(json)`, `hourlyPrice(provider, region, type)` (null when unknown), `monthlyCost`, `projectedMonthlyCost`; `HOURS_PER_MONTH = 730` |

**Primary / replica zone-labeled VM affinity (`ZonePlan`, ported from `~/ws/cloud-redis-manager` `placement.ts` / `nodes.ts` / `08-redis-create.md` §3)**

Cloud subnets (Alibaba Cloud vSwitch / AWS Subnet) are **single-AZ resources**, and HA Redis topologies (Primary-Replica, Sentinel, Cluster) require placing primaries and replicas in distinct availability zones so a single-AZ failure cannot take down both copies of a shard.

- **Placement roles (`PlacementRole`)**: `PRIMARY`, `REPLICA`, `SENTINEL`, `ANY` (default when no role is specified).
- **Affinity modes (`AffinityMode`)**:
  - `STRICT_ROLE_ZONE`: every slot must match its planned `(zoneId, subnetId)` and `replicaZoneIds` must be disjoint from `primaryZoneId` (400 `INVALID_PARAM` otherwise). Provisioned VMs are labeled with their exact role (`PRIMARY` / `REPLICA` / `SENTINEL`).
  - `ANTI_AFFINITY` (default when `zonePlan` is supplied): pins primaries to `primaryZoneId` and replicas to `replicaZoneIds` (preferring disjoint zones; warns when only 1 zone exists, e.g. single-zone dev) and labels VMs with their role.
  - `ANY`: legacy round-robin over `zoneSubnets[]` or single `(zoneId, subnetId)` with `placementRole = ANY` (or explicit `placementRole` on the request).
- **VM tags & persisted labels**: every launched VM receives cloud tags (AWS `TagSpecifications`, Aliyun `Tag.N`, Docker labels `cpa.zone`, `cpa.role`, `cpa.affinityGroup`): `cpa:zone=<zoneId>`, `cpa:role=<primary|replica|sentinel|any>`, and optional `cpa:affinity-group=<affinityGroup>`, plus the DB column `cloud_vm.placement_role` (indexed with `zone_id` for fast lookup by `cachecloud-web` host placement — see integration design §5.4).

`VmService.create()` (§3.15) = `NetworkGuard` → `ZonePlanner.planSlots` → `LaunchRequestValidator` (validates every planned zone & subnet) → `InstanceSpecSelector` (when `instanceType` is null) → rows (`zone_id`, `subnet_id`, `placement_role` per slot) → `runInstances` per `(zoneId, subnetId, placementRole)` group. `POST /v1/vms/estimate` returns the selected spec, per-slot `zoneAssignments` (`[{slotIndex, placementRole, shardIndex, zoneId, subnetId}]`) and `projectedMonthlyCost` without creating anything.

**Docker canned specs** (`cpa.docker.instance-specs`, `name(cpu,memoryMb,arch)`): `dev-1vcpu-2gb(1,2048,x86_64)` (below the floor), `dev-2vcpu-4gb(2,4096,x86_64)`, `dev-4vcpu-8gb(4,8192,x86_64)`, `dev-8vcpu-16gb(8,16384,x86_64)`, `dev-2vcpu-4gb-arm(2,4096,arm64)` (exercises `ARCH_NOT_ALLOWED`).

### 3.8 `provider.aliyun`

| Class | Responsibility | Key points |
|---|---|---|
| `AliyunClientFactory` | SDK clients from a `CloudCredential` | `ecsClient(c, regionId)` → `com.aliyun.ecs20140526.Client`, `vpcClient(c, regionId)` → `com.aliyun.vpc20160428.Client`, cached in `CredentialClientRegistry`; builds `com.aliyun.credentials.Client` from `Config` per auth type — `access_key` / `sts` (+`securityToken`) / `ram_role_arn` (+`roleArn`, `roleSessionName`, `externalId`, `policy`, `roleSessionExpiration`) / default chain `new Client()`; `teaopenapi.models.Config().setCredential(cred).setRegionId(regionId)` with `endpoint` unset (SDK endpoint rule); timeouts from `cpa.provider.default-timeout-ms`; `ram_role_arn` + `baseFromRuntime` → `CpaException(INVALID_PARAM)` (v1 limitation) |
| `AliyunModelMapper` | SDK → normalized (pure) | `toVmStatus(ecsStatus, action)`, `toVmInstance`, `toVpc`, `toSubnet`, `toInstanceSpec`, `toImage`, `toCallerIdentity`; memory MB → GB `ceil(mb/1024)` |
| `AliyunCloudProvider` | `@Component("aliyunCloudProvider")` | every call wrapped in `invoke(Supplier)` catching `TeaException` → `ProviderException`; API mapping in §3.10; `ensureSecurityGroup`: `DescribeSecurityGroups(VpcId, Name)` → create if missing → `DescribeSecurityGroupAttribute` → `AuthorizeSecurityGroup` for missing rules (idempotent by protocol/port range/cidr); `ensureSshKeyPair`: `DescribeKeyPairs` / `ImportKeyPair` per §3.17 |

### 3.9 `provider.aws`

| Class | Responsibility | Key points |
|---|---|---|
| `AwsClientFactory` | SDK v2 clients | `provider(c)` per auth type: `AK_SK` → `StaticCredentialsProvider(AwsBasicCredentials)`; `STS_TOKEN` → `StaticCredentialsProvider(AwsSessionCredentials(ak, sk, token))`; `ASSUME_ROLE` → `StsAssumeRoleCredentialsProvider.builder().stsClient(stsClient(baseProvider)).asyncCredentialUpdateEnabled(true).refreshRequest(AssumeRoleRequest{roleArn, roleSessionName, externalId, durationSeconds, policy})` with `baseProvider` = static ak/sk or `DefaultCredentialsProvider` per `baseSource`; `RUNTIME_IDENTITY` → `DefaultCredentialsProvider.create()`; `ec2Client(c, regionId)` with `UrlConnectionHttpClient` and configured timeouts; `stsClient(c)` in `aws.sts-region`; all cached in `CredentialClientRegistry`, `StsCredentialsProvider` instances registered for `close()` |
| `AwsModelMapper` | SDK → normalized (pure) | `toVmStatus(stateName, action)`: `pending` → `PENDING` (CREATE/unknown) or `STARTING` (START); `shutting-down` → `TERMINATING`; `stopping` → `STOPPING`; `running/stopped/terminated` direct; `toVmInstance(Instance, az)`: cpu = `cpuOptions.coreCount × threadsPerCore` (fallback `vCpuInfo`), memory from the spec catalog, disk = Σ `blockDeviceMappings.ebs.volumeSize`; `toCallerIdentity` |
| `AwsCloudProvider` | `@Component("awsCloudProvider")` | `invoke()` catches `Ec2Exception` / `StsException` → `ProviderException`; `runInstances`: `MinCount=MaxCount`, `ClientToken`, `UserData` (Base64), `TagSpecifications` (请求 tag，**不含** `Name`), `BlockDeviceMappings`（根盘设备名取 AMI 的 `RootDeviceName`，缺失时回落 `/dev/sda1`）, and when `assignPublicIp` is set `NetworkInterfaces(DeviceIndex 0, SubnetId, Groups, AssociatePublicIpAddress)` **instead of** top-level `SubnetId`/`SecurityGroupIds`; 批次内每台实例在 `runInstances` 之后单独 `createTags` 写入唯一 `Name`（`<namePrefix>-<clientToken摘要8位>-<批内序号>`）; `listInstances` by `instance-id` / `private-ip-address` filters（两个维度分别过滤后合并）; `describeVpcs` / `describeSubnets` / `describeImages` 跟随 `nextToken` 分页; `ensureSecurityGroup` via `describeSecurityGroups` → `createSecurityGroup` → `authorizeSecurityGroupIngress` for missing `IpPermissions`（每个 `intraCidrs` 网段一条子网内互访规则）; `deleteInstance` → `releaseDisks=false` 时先 `modifyInstanceAttribute` 清除卷的 `deleteOnTermination`，再 `terminateInstances`; `ensureSshKeyPair`: `describeKeyPairs` / `importKeyPair` per §3.17 |

### 3.9b `provider.gcp`

| Class | Responsibility | Key points |
|---|---|---|
| `GcpClientFactory` | Google Auth + REST clients | Official `google-auth-library-oauth2-http` (Java 8, zero gRPC runtime/Netty/Protobuf/`log4j-api`). Reuses the 4 `CredentialAuthType` values (with column-length upgrade in `sql/1.1.sql` for encrypted SA JSON & `<zone>/<name>` IDs; `projectId` from `extra.projectId`, fallback SA JSON `project_id`, target SA email, `quotaProjectId`, env vars, or GCE metadata): `AK_SK` → `ServiceAccountCredentials.fromStream(accessKeySecret)` (`accessKeyId` = SA `client_email`, auto-extracted when omitted); `STS_TOKEN` → static `GoogleCredentials.create(new AccessToken(securityToken, null))` (expiration enforced by `CredentialService` so tokens within 5 min of expiry remain usable without triggering non-refreshable `IllegalStateException`); `ASSUME_ROLE` → `ImpersonatedCredentials.create(sourceCredentials, targetPrincipal=roleArn, ..., lifetime)` with `baseSource=STORED` (base SA JSON) or `baseSource=RUNTIME` (host ADC / GCE metadata); `RUNTIME_IDENTITY` → `GoogleCredentials.getApplicationDefault()`. Scoped to `https://www.googleapis.com/auth/compute`. Cached per `(credentialId, cacheKey)` in `CredentialClientRegistry`. |
| `GcpComputeClient` | Compute Engine v1 REST client | Lightweight Jackson + `HttpURLConnection` wrapper around `https://compute.googleapis.com/compute/v1/projects/{project}/...` using `GoogleCredentials.getRequestMetadata()` Bearer auth and configured timeouts. Handles `nextPageToken` pagination, `404` resource-not-found, `409` duplicate, and `429`/`503`/`rateLimitExceeded`/`quotaExceeded` → `ProviderException(..., throttling=true)`. |
| `GcpModelMapper` | REST JSON → normalized (pure) | `toVmStatus(gceStatus, action)`: `PROVISIONING`/`STAGING` → `PENDING` (`STARTING` on `START_VM`); `RUNNING` → `RUNNING`; `STOPPING`/`SUSPENDING` → `STOPPING`; **`TERMINATED`/`SUSPENDED` → `STOPPED`** (GCE calls a stopped VM `TERMINATED`, while a deleted VM disappears with 404); `toInstanceSpec` maps `guestCpus`, `memoryMb`, ARM64 (`t2a`/`c4a`), family & category; normalizes GCP labels (`[a-z0-9_-]`) and canonical instance IDs (`<zone>/<name>`). |
| `GcpCloudProvider` | `@Component("gcpCloudProvider")` | `code = "gcp"`, `displayName = "GCP (Google Cloud Platform)"`. `verifyCredential` validates token + `GET /projects/{project}`; `listRegions`/`listZones`/`listInstanceSpecs`/`listImages` (`cpa.provider.gcp.image-projects`); `listVpcs`/`createVpc` (custom subnet mode)/`deleteVpc`; `listSubnets`/`createSubnet`/`deleteSubnet`; `ensureSecurityGroup` idempotently creates/updates VPC firewall rules targeting network tag `securityGroupName` (`tcp:22`, `tcp:6379-65535`, intra-subnet `all`，`sourceRanges` 合并 `intraCidrs` 全部网段); `ensureSshKeyPair` validates and returns key ref (injected via GCE metadata `ssh-keys` at launch); `runInstances` submits per-instance `instances.insert` with deterministic UUID `requestId` from `clientToken`, decodes Base64 `userData` to raw `#cloud-config` UTF-8 for GCE metadata `user-data`, attaches `ONE_TO_ONE_NAT` only when `assignPublicIp=true`, boot/data `pd-balanced` disks (`autoDelete=true`), network tag & labels; `listInstances` via `aggregated/instances`（带服务端 `filter` 过滤，避免全项目扫描）; `start`/`stop`/`reset`/`delete`（`releaseDisks=false` 时先 PATCH 置 `autoDelete=false` 再删除实例）; 错误码以 Google 规范 status 为主，`reason` 作为补充信息。 |

### 3.10 Provider API mapping and status mapping

| Capability | Alibaba Cloud (ECS `20140526`, VPC `20160428`) | AWS (EC2 / STS, SDK v2) | GCP (Compute Engine v1 REST + `google-auth`) |
|---|---|---|---|
| Verify credential / caller identity | STS `GetCallerIdentity` (`AccountId`, `Arn`, `UserIdentityType`); fallback `DescribeRegions` | `StsClient.getCallerIdentity()` (`Account`, `Arn`, `UserId`) | OAuth2 token refresh + `GET /projects/{project}` → `accountId=projectId`, `arn=gcp:project:<project>:sa:<email>` |
| Regions / zones | `DescribeRegions` / `DescribeZones(RegionId)` | `describeRegions(allRegions=false)` / `describeAvailabilityZones` | `regions.list` / `zones.list` (filtered by region) |
| Types available in a zone | `DescribeAvailableResource(DestinationResource=InstanceType, ZoneId, InstanceChargeType=PostPaid)` | `describeInstanceTypeOfferings(LocationType=availability-zone)` | `zones/{zone}/machineTypes` (or region `aggregated/machineTypes`) |
| Specs + arch | `DescribeInstanceTypes` → `Cpu`, `Memory`, `CpuArchitecture` (verify; fallback name) | `describeInstanceTypes` → `VCpuInfo.DefaultVCpus`, `MemoryInfo.SizeInMiB`, `ProcessorInfo.SupportedArchitectures` | `machineTypes` → `guestCpus`, `memoryMb`, `t2a`/`c4a` → `arm64` else `x86_64` |
| Images + arch | `DescribeImages(ImageOwnerAlias=system, OSType=linux, Platform∈{CentOS,Ubuntu})` → `Architecture` (verify) | `describeImages(Owners=<configured ids>, Filters state=available)` → `Architecture` | `projects/{imageProject}/global/images` (non-deprecated, `architecture`) |
| VPC create / delete / list | `CreateVpc` / `DeleteVpc` / `DescribeVpcs` | `createVpc` / `deleteVpc` / `describeVpcs` | `global/networks` (`autoCreateSubnetworks=false` on create) |
| Subnet create / delete / list | `CreateVSwitch` / `DeleteVSwitch` / `DescribeVSwitches` | `createSubnet` / `deleteSubnet` / `describeSubnets` | `regions/{region}/subnetworks` |
| Security group | `CreateSecurityGroup(VpcId)`, `AuthorizeSecurityGroup` (ingress), `DescribeSecurityGroups`, `DescribeSecurityGroupAttribute` | `createSecurityGroup(VpcId)`, `authorizeSecurityGroupIngress`, `describeSecurityGroups` | `global/firewalls` (idempotent ingress rules per VPC scoped by `targetTags=[sgName]`) |
| SSH key pair (import CacheCloud's public key) | `DescribeKeyPairs(KeyPairFingerprint)`, `ImportKeyPair(KeyPairName, PublicKeyBody)`, `RunInstances(KeyPairName)` | `describeKeyPairs(KeyNames)` → `KeyFingerprint`, `importKeyPair(KeyName, PublicKeyMaterial)`, `runInstances(KeyName)` | Deterministic ref + GCE instance metadata `ssh-keys` (`<user>:<pubKey>`) + `cloud-init` `user-data` |
| Create VMs | `RunInstances(InstanceChargeType=PostPaid, ZoneId, VSwitchId, SecurityGroupId, KeyPairName, UserData(b64), SystemDisk.Size, DataDisk.N.Size, InternetMaxBandwidthOut when assignPublicIp, Amount, ClientToken)` | `runInstances(ImageId, InstanceType, Min=Max=count, ClientToken, KeyName, UserData, BlockDeviceMappings, TagSpecifications [, NetworkInterfaces])` | `zones/{zone}/instances` (`insert`, `requestId=UUID(clientToken+i)`, raw `#cloud-config` in `metadata.user-data`, `pd-balanced` disks, `ONE_TO_ONE_NAT` if `assignPublicIp`, tags & labels) |
| List / get VMs | `DescribeInstances(InstanceIds=[…])` → `PrivateIpAddress.IpAddress[]`, `Status`, `Cpu`, `Memory` | `describeInstances(Filters instance-id=…)` → `Reservations → Instances` | `aggregated/instances` & `zones/{zone}/instances/{name}` (canonical ID `<zone>/<name>`) |
| Start / stop / reboot | `StartInstance` / `StopInstance(ForceStop, StoppedMode=StopCharging)` / `RebootInstance(ForceStop)` | `startInstances` / `stopInstances(Force)` / `rebootInstances` | `instances.start` / `instances.stop` / `instances.reset` |
| Delete VM | `DeleteInstance(Terminate=true)` | `terminateInstances` | `instances.delete` |
| Idempotency token | `ClientToken` = `cpa-op-<operationId>-<zone>` | `ClientToken` = same | `requestId` = deterministic UUIDv3 from `clientToken + "-" + index` |
| "Gone" after release | instance vanishes from `DescribeInstances` | `terminated`, later vanishes | HTTP `404` / vanishes from `aggregated/instances` |
| Static credentials | `credentials-java` `Config.type = access_key` / `sts` (+`securityToken`) | `StaticCredentialsProvider` with `AwsBasicCredentials` / `AwsSessionCredentials` | `ServiceAccountCredentials.fromStream` (`AK_SK`) / `GoogleCredentials.create(AccessToken)` (`STS_TOKEN`) |
| Assume role (auto-refresh) | `Config.type = ram_role_arn` + `roleArn`, `roleSessionName`, `externalId`, `policy`, `roleSessionExpiration` | `StsAssumeRoleCredentialsProvider` with `refreshRequest(AssumeRoleRequest{…})` | `ImpersonatedCredentials` (`targetPrincipal=roleArn`, `baseSource=STORED|RUNTIME`, `lifetime`) |
| Runtime identity | `new Client()` default chain (`ALIBABA_CLOUD_*` env, `~/.alibabacloud/credentials`, ECS RAM role, OIDC role) | `DefaultCredentialsProvider.create()` (env/system props, shared file, ECS container, EC2 instance profile, `AWS_WEB_IDENTITY_TOKEN_FILE`) | `GoogleCredentials.getApplicationDefault()` (GCE metadata server, GKE Workload Identity, `GOOGLE_APPLICATION_CREDENTIALS`) |

SDK exceptions (`com.aliyun.tea.TeaException`, `software.amazon.awssdk.services.ec2.model.Ec2Exception`, `StsException`, GCE REST error JSON) → `ProviderException(providerCode, code, message)`; throttling (`Throttling`, `Throttling.User`, `RequestLimitExceeded`, `rateLimitExceeded`, `quotaExceeded`, HTTP `429`/`503`) inside the poller → skip the tick instead of failing the operation.

**Normalized `VmStatus` mapping**

| `VmStatus` | Alibaba Cloud ECS `Status` | AWS EC2 `State.Name` | GCP GCE `status` |
|---|---|---|---|
| `PENDING` | `Pending` | `pending` (action = CREATE or unknown) | `PROVISIONING`, `STAGING` (action ≠ START) |
| `STARTING` | `Starting` | `pending` (action = START) | `PROVISIONING`, `STAGING` (action = START) |
| `RUNNING` | `Running` | `running` | `RUNNING` |
| `STOPPING` | `Stopping` | `stopping` | `STOPPING`, `SUSPENDING` |
| `TERMINATING` | `Stopping` (action = DELETE) | `shutting-down` | `STOPPING` (action = DELETE) |
| `STOPPED` | `Stopped` | `stopped` | `TERMINATED`, `SUSPENDED` |
| `TERMINATED` | instance not found | `terminated` or not found | instance not found (`404`) |
| `UNKNOWN` | anything else | anything else | anything else |

AWS `pending` / `shutting-down` are ambiguous between start/create and terminate; the mapper therefore takes the `OperationAction`. Whether Alibaba Cloud reports a distinct `Starting` status must be confirmed in the real-account smoke test (plan phase 6). Docker mapping: §3.12.

### 3.11 `provider.mock`
`@ConditionalOnProperty("cpa.mock.enabled=true") @Component("mockCloudProvider")`. In-memory VPCs/subnets/instances; instances start `PENDING` and advance one state per `listInstances` call (`PENDING→STARTING→RUNNING`, `STOPPING→STOPPED`, `TERMINATING→TERMINATED` then removed); private IPs `192.0.2.x`; `verifyCredential` → `arn:aws:sts::000000000000:assumed-role/mock/mock`; `ensureSecurityGroup` → `sg-mock`; `SshProbe` short-circuits to `true`. Use it for unit tests and API-shape checks on machines without Docker — nothing real is created and the IPs are not routable.

### 3.12 `provider.docker` — local dev mode: containers as VM instances

**Purpose.** A realistic local loop with zero cloud credentials: the adaptor creates **local Docker containers that behave like cloud VMs** — stable private IP on a dedicated bridge network, SSH on port 22 with the CacheCloud bootstrap user, CacheCloud directories and the tools CacheCloud needs (`wget`, `tar`, `ps`, `top`). Everything downstream is real: the poller sees `RUNNING`, the SSH probe succeeds, `cachecloud-web` registers the container into `machine_info` over SSH, deploys Redis on it, releases it. Pattern from `cloud-redis-manager`: *VM lifecycle has two backends behind the same interface — containers in dev/CI, cloud APIs in production — and the docker package is the only place that knows about Docker.*

| Item | Design |
|---|---|
| Provider code | `docker` (display `本地Docker(开发)`); `@ConditionalOnProperty("cpa.docker.enabled=true") @Component("dockerCloudProvider")`; **dev-only** — `StartupValidator` refuses to start with it enabled unless the profile starts with `local` |
| Credential | seeded row `cloud_credential{name="local-docker", provider_code="docker", auth_type="RUNTIME_IDENTITY"}` auto-created at startup; `verifyCredential` → `arn:local:docker:dev`, no network call |
| Engine access | `DockerEngine` interface (`run`, `stop`, `start`, `restart`, `rm`, `inspect`, `ps`, `networkInspect`, `networkCreate`) implemented by `DockerCliEngine` — `docker` CLI via `ProcessBuilder` with `--format {{json .}}` parsed by Jackson; `FakeDockerEngine` in tests; fixed argument vectors (no shell) |
| Topology | bridge network `cpa-devnet` (`172.28.0.0/24`, created if missing, labelled `cpa.devnet=true`) backs `regionId="local"`, `vpcId="vpc-local"`, and **logical multi-AZ dev zones** from `cpa.docker.zones` (default `devnet-1,devnet-2`; canned subnets `subnet-devnet-1`, `subnet-devnet-2`, with `subnet-devnet` accepted as an alias for `subnet-devnet-1`), so cross-zone primary/replica placement and role affinity (§3.7, integration §5.4) run end to end locally. Containers get **static IPs** from `172.28.0.11` upward (`IpAllocator`: lowest address neither live in `cloud_vm.private_ip` nor present in `docker network inspect`), passed as `docker run --ip`; `docker start` keeps the IP, so `machine_info.ip` survives stop/start |
| Labels | every container carries `cpa.managed=true`, `cpa.vmId=<id>`, `cpa.operation=<clientToken>`, `cpa.zone=<zoneId>`, `cpa.role=<placementRole>` (and optional `cpa.affinityGroup`); `listInstances` = `docker ps -a --filter label=cpa.managed=true`; unlabelled containers are never touched |
| Instance specs / disk | canned specs (§3.7) → `--cpus`, `--memory <n>g`; `disk_gb` = `cpa.docker.disk-gb` (40) — containers have no fixed disk |
| Images | `cpa.docker.images`, default `cpa-dev-vm:ubuntu-22.04` (osType `ubuntu` → `disType=1`) and `cpa-dev-vm:debian-12`; built from `docker/dev-vm/Dockerfile` + `entrypoint.sh` (§12.2); a missing image fails fast with `PROVIDER_ERROR("镜像不存在, 请先构建: …")` |
| Bootstrap | **cloud-init equivalent**, same inputs and end state (§3.17): `DockerBootstrap` passes `CPA_SSH_USER`, `CPA_SSH_UID`, `CPA_SSH_PASSWORD`, `CPA_SSH_PUBLIC_KEY` as container environment; the entrypoint creates the group/user, sets the password or `authorized_keys`, forces `PasswordAuthentication yes`, creates `/opt/cachecloud/{conf,data,logs}` + `/data/redis` owned by the user, then `exec sshd -D`. Kernel sysctls (`vm.overcommit_memory`, THP) are not applied (not namespaced; would need `--privileged`) — Redis only logs a warning; `net.core.somaxconn=511` is applied via `--sysctl` |
| Security group / key pair | `ensureSecurityGroup` → `sg-local` (no-op; bridge isolation plays the SG role); `ensureSshKeyPair` → a local reference (no provider key pair exists in docker mode) |
| Lifecycle mapping | `docker inspect .State.Status`: `created` → `PENDING`, `running` → `RUNNING`, `paused`/`exited` → `STOPPED`, `restarting` → `REBOOTING`, `removing`/not found → `TERMINATING`/gone; `start` → `docker start`; `stop(force)` → `docker stop -t <grace|0>`; `reboot` → `docker restart`; `delete` → `docker rm -f`; `runInstances` → `docker run -d --name cpa-vm-<vmId> …`, one container per instance |
| Ports | SSH and Redis ports are reached on the container IP — Linux routes bridge networks, so CacheCloud's fixed SSH port 22 needs no mapping; optional `cpa.docker.publish-debug-ports=true` publishes 22 on a random `127.0.0.1` port (`extra_json.debugPort`) for manual `ssh -p` |
| Reachability rule | the adaptor's `SshProbe` and `cachecloud-web` must run where container IPs are routable: Linux hosts natively; macOS/Windows → run the adaptor (and ideally `cachecloud-web`) as containers on `cpa-devnet` (§12.2). The developer's laptop is never registered as a host |
| IP reuse | a released IP returns to the pool; `cachecloud-web`'s `registerToHostPool` re-enables an old offline `machine_info` row with the new `extraDesc` (integration design §5.1) |
| Dev hygiene | `GET /v1/local/status` (image, network, used IPs, CLI version) and `POST /v1/local/reset` (`docker rm -f` of all `cpa.managed=true` containers, rows marked `TERMINATED`; `machine_info` untouched) — `LocalController` |

`DockerModelMapper` (pure) turns recorded `docker inspect` / `ps` JSON into the normalized models; `DockerCloudProvider` holds only command construction and IP allocation. **Not emulated**: cloud latency, security groups, quotas/throttling, billing, cross-account auth types, cloud-init itself, kernel sysctls, public IPs — those stay with the real-account smoke tests (plan phases 6–7).

### 3.13 `credential`

| Class | Responsibility | Key methods |
|---|---|---|
| `CredentialService` | CRUD + validation + crypto + verify + audit | `create`, `update`, `delete`, `page`, `get`, `verify`, `reset`, `assumeRoleTemplate`; **`CloudCredential loadDto(Long id)`** — the single place that decrypts; enforces the `STS_TOKEN` expiry guard (§9) |
| `AuditLogService` | `log(client, action, resourceId, detail, ip, requestId)` | one `cloud_audit_log` row per credential VIEW / CREATE / UPDATE / DELETE / VERIFY / RESET; `detail` pre-masked |
| `AssumeRoleTemplateService` | documents for the account owner | AWS: trust policy with `sts:ExternalId`, least-privilege EC2/VPC/STS policy, `aws iam …` commands; Alibaba Cloud: RAM trust policy + authorization policy |
| `CredentialController` | `/v1/credentials/**` | endpoints in §5.3; reads `cpa.client` for audit |
| DTOs | `CreateCredentialRequest`, `UpdateCredentialRequest` (all optional), `CredentialVO` (masked), `VerifyResultVO`, `AssumeRoleTemplateVO` | Bean Validation on `name`, `providerCode`, `authType`, sizes |

**Auth types — what is stored and how each SDK consumes it.** AWS STS issues temporary credentials = access key + secret + **session token** + expiration; "the token" is that session token. Three of the four types are STS-backed.

| `authType` | Stored (encrypted unless noted) | AWS SDK v2 | Alibaba Cloud (`credentials-java` `Config.type`) | Refresh |
|---|---|---|---|---|
| `AK_SK` | `accessKeyId`, `accessKeySecret` | `StaticCredentialsProvider(AwsBasicCredentials)` | `access_key` | n/a |
| `STS_TOKEN` — temporary credentials handed to the adaptor by an external broker | + `securityToken`, `tokenExpiration` | `StaticCredentialsProvider(AwsSessionCredentials)` | `sts` + `securityToken` | **none** — the adaptor enforces the expiration |
| `ASSUME_ROLE` — role assumed via STS (cross-account BYOC or same account) | base ak/sk when `baseSource=STORED`; `roleArn`, `roleSessionName`, `externalId`, `roleSessionDurationSeconds`, `sessionPolicyJson` (plain) | `StsAssumeRoleCredentialsProvider` (auto re-assume; `resolveCredentials()` blocks while a refresh fails) | `ram_role_arn` (`baseSource=RUNTIME` **not supported** in v1) | automatic (SDK) |
| `RUNTIME_IDENTITY` — ambient identity of the ops host | nothing | `DefaultCredentialsProvider.create()` | `new Client()` default chain | automatic |

**Validation matrix (400 `INVALID_PARAM`)**

| authType | required | forbidden | defaults |
|---|---|---|---|
| `AK_SK` | `accessKeyId`, `accessKeySecret` | `securityToken`, `roleArn`, `externalId` | — |
| `STS_TOKEN` | + `securityToken`, `tokenExpiration` (in the future) | `roleArn` | — |
| `ASSUME_ROLE` | `roleArn` (format per provider: `^arn:aws(-[a-z0-9]+)?:iam::\d{12}:role/.+` / `^acs:ram::\d+:role/.+`); ak/sk iff `baseSource=STORED` | `securityToken`; ak/sk when `baseSource=RUNTIME`; `baseSource=RUNTIME` on aliyun | `baseSource=STORED`, `externalId` = random 16 chars (returned once), `roleSessionName=cachecloud-provider-adaptor`, duration from `cpa.credential.default-role-duration-seconds` (AWS 900–43200, bounded by the role's maximum) |
| `RUNTIME_IDENTITY` | — | any secret or role field | — |

**Create / update flow** (`verify=true` by default, the reference project's "a saved value the provider does not know would be a silent lie"): validate → build plaintext `CloudCredential` → `provider.verifyCredential()` (`GetCallerIdentity`; failure → 422 `PROVIDER_ERROR`, nothing persisted; success → `identity_arn` saved) → encrypt → `SecretFingerprint` duplicate check (409) → upsert → audit → evict `CredentialClientRegistry` / `MetadataService` caches → `CallerIdentity {accountId, userId, arn}` is what `verify` returns, so an operator sees *which principal* a credential resolves to.

**Delete protection**: a credential referenced by any live `cloud_vm`, `cloud_vpc` or `cloud_subnet` row → 409.

### 3.14 `network`

| Class | Responsibility | Key methods |
|---|---|---|
| `NetworkService` | VPC/subnet orchestration over DB + provider | `listVpcs`, `syncVpcs` (upsert live VPCs as `managed=0`, keep `managed=1` for known), `createVpc`, `deleteVpc`; the same four for subnets; `createSubnet` and `createVpc` pass through `NetworkGuard` (§3.16) |
| `VpcController` / `SubnetController` | `/v1/vpcs/**`, `/v1/subnets/**` | sync returns the VO; create / delete return **202** with an Operation |

Create/delete run through `OperationService.submit` (§3.18); the poller completes them when the resource is `Available` (create) or gone (delete). Deleting a `managed=0` row → 409. In production (`strict` network mode) `createVpc` is refused: CacheCloud adopts the existing home VPC via `sync`.

### 3.15 `vm`

| Class | Responsibility | Key methods |
|---|---|---|
| `VmService` | VM lifecycle over DB + provider | `create`, `estimate`, `page`, `get(id, refresh)`, `getByIp`, `sync`, `start` / `stop` / `reboot` / `delete`, `updateHostPool` |
| `VmBootstrapService` | what a fresh VM needs | `userData(keypairMode)` via `CloudInitUserData`; `ensureSecurityGroup(c, region, vpc, subnetCidr)`; `SecurityGroupSpec` from `cpa.bootstrap.*` + home IP; delegates key-pair handling to `SshKeyPairService` |
| `SshKeyPairService` | imports CacheCloud's **public** key as a provider key pair, idempotently per credential + region | `SshKeyPairRef ensure(c, regionId)` → `CloudProvider.ensureSshKeyPair`, cached; `publicKeyFingerprint()` is the only thing logged (§3.17) |
| `SshProbe` | TCP reachability of port 22 | `isOpen(ip, port, timeoutMs)` via `Socket.connect`; `mock` → `true`; bounded by `cpa.operation.ssh-probe-timeout-minutes`; switch `cpa.operation.ssh-probe-enabled` |
| `NetworkGuard`, `InstanceMetadataDetector` | the same-VPC rule | §3.16 |
| `LaunchSettingService` / `LaunchSettingController` | runtime launch defaults per `(credentialId, regionId, roleScope)` | `/v1/launch-settings` (`GET`, `PUT`); validates on save against live catalog + `VmRules` (§3.7), merges `roleScope → DEFAULT → YAML` for `VmService.estimate/create` |
| `VmController` | `/v1/vms/**` | endpoints in §5.3 |
| `CloudVm` / `CloudLaunchSetting` | entities mirroring `cloud_vm` / `cloud_launch_setting` | §4 |

**`create()`**: `NetworkGuard.check` → `ZonePlanner.planSlots` → `LaunchRequestValidator.validate` (one 400 listing every problem, incl. per-slot `subnet.zoneId == slot.zoneId` and anti-affinity rules) → `InstanceSpecSelector` when `instanceType` is null → insert operation `CREATE_VM` (`PENDING`, `request_json` without user-data) → insert one `cloud_vm` row per planned slot (`PENDING`, `instance_id = NULL`, `create_operation_id = op.id`, `zone_id`, `subnet_id`, `placement_role`, `target_status = RUNNING`, `cpu`/`memory_gb` from the spec) → `SshKeyPairService.ensure` + `ensureSecurityGroup` → `runInstances` once per `(zoneId, subnetId, placementRole)` group with `clientToken = cpa-op-<operationId>-<zone>-<role>` and tags `cpa:zone`, `cpa:role`, optional `cpa:affinity-group` → back-fill `instance_id`s (and record `vmIds`/`instanceIds` in `result_json`; set `resource_id = instanceId` when `count == 1`, `NULL` for batches) → mark operation `RUNNING` → 202. On `ProviderException`: delete/mark `FAILED` only rows with `instance_id IS NULL`; if an earlier group already succeeded (rows have real `instance_id`s), keep those rows persisted (never orphan billable instances silently), record them in `result_json`, mark the operation `FAILED`, and return 422.

**`delete()` guard**: `host_pool_status == REGISTERED` → 409 `CONFLICT` unless `force=true`.
**`sync()`**: `listInstances` for the VPC (or the whole region); upsert rows (`managed=0` for unknown instances), refresh status/specs; rows missing from the cloud → `TERMINATED` if they were `TERMINATING`, else `UNKNOWN`.
**`estimate()`**: `NetworkGuard` → validation → selection → `{spec, zoneAssignments, projectedMonthlyCost}`; no side effects.

### 3.16 Network reachability guard — the same-VPC rule

**Why.** `cachecloud-web` and the adaptor run on **one VM inside the home VPC** (§2.2, §12.1), so network reachability is a property of one host. A VM created in a VPC or region that host cannot route to is unusable and billable. Production must therefore *prove* "same network" before any cloud call.

| Element | Design |
|---|---|
| Home network, declared | `cpa.network.home.provider-code`, `region-id`, `vpc-id`, `private-ip` (the ops host's private IP inside that VPC), optional `subnet-id`; mandatory in `strict` mode |
| Home network, detected | `InstanceMetadataDetector` (1 s timeout, never throws): Alibaba Cloud `http://100.100.100.200/latest/meta-data/{instance-id,region-id,zone-id,vpc-id,private-ipv4}`; AWS IMDSv2 (`PUT` token, then `/latest/meta-data/{instance-id,placement/region,network/interfaces/macs/<mac>/vpc-id,local-ipv4}`); GCP metadata server (`Metadata-Flavor: Google`, `http://metadata.google.internal/computeMetadata/v1/instance/{id,zone,network-interfaces/0/network,network-interfaces/0/ip}`); `docker` / `mock` / bare metal → none |
| Enforcement mode | `cpa.network.enforce-mode`: `online` → **`strict`**, `test` → `warn`, `local` → `off`. `strict`: target `vpcId` = `home.vpc-id` **or** ∈ `cpa.network.allowed-vpcs` (explicitly peered), **and** `regionId` = `home.region-id`; otherwise `409 VPC_MISMATCH`. `warn`: same evaluation, logged and returned as `warnings[]` but allowed. `off`: skipped (local home is `vpc-local`/`cpa-devnet` by construction) |
| Startup self-check | `strict` + metadata available: detected `vpc-id`/`region-id` must equal the declared ones, otherwise **refuse to start** (`"当前主机位于 VPC <detected>/<region>, 与 cpa.network.home 配置 <declared> 不一致"`); metadata unavailable → `WARN` that the check is declarative only; `strict` without `home.vpc-id` → refuse to start |
| Check points | `VmService.create()`, `VmService.estimate()`, `NetworkService.createSubnet()` (must be inside the home VPC), `NetworkService.createVpc()` (**refused in strict mode**); `sync` is exempt (read-only) |
| Error contract | `409 {"code":"VPC_MISMATCH","message":"目标VPC <vpcId>(region <r>) 不是CacheCloud所在VPC <home.vpcId>(<home.regionId>), 无法访问其中主机; 如已配置VPC对等连接请加入 cpa.network.allowed-vpcs","data":{"targetVpcId","targetRegionId","homeVpcId","homeRegionId","enforceMode"}}` |
| Security-group defaults | `cpa.bootstrap.allow-ssh-cidrs` / `allow-redis-cidrs` default to `<home.private-ip>/32`, so the co-located ops host is admitted to the SG the adaptor creates; application CIDRs are still added through `allow-redis-cidrs` |
| SSH probe | co-location makes the probe meaningful in production (`ssh-probe-enabled=true`); disable it only for split deployments where the adaptor has no route |

```mermaid
flowchart LR
  REQ["POST /v1/vms\n{credentialId, regionId, vpcId, subnetId}"] --> NG{"NetworkGuard.check()\nenforce-mode?"}
  NG -- off --> OK[continue]
  NG -- warn --> W["evaluate; log WARN + warnings[]"] --> OK
  NG -- strict --> CMP{"vpcId == home.vpc-id\nor vpcId ∈ allowed-vpcs\nAND regionId == home.region-id?"}
  CMP -- yes --> OK
  CMP -- no --> ERR["409 VPC_MISMATCH\n(no cloud call, nothing billed)"]
  OK --> VAL["LaunchRequestValidator"] --> CREATE["cloud_vm rows + runInstances"]
```

The caller repeats the check early (`cachecloud-web` `preview`, integration design §3.5 and §4.4); the adaptor remains the authority, and `registerToHostPool`'s real SSH login is the last line of defence. Peered VPCs are supported only by explicit configuration on both sides.

### 3.17 SSH access — bootstrap and key pair strategy

**What a VM must satisfy** (from CacheCloud's code): SSH on port 22 as `cachecloud.machine.ssh.name` with the global password (`cachecloud.ssh.auth.type=1`) or the global private key (`=2`, file `cachecloud.public.key.pem`, default `/opt/ssh/id_rsa`); `wget`, `tar`, `ps`, `top`, `df`, `mount`, write access to `/opt/cachecloud` (Redis is installed at first deployment by `wget` from the resource repository — `RedisConfigTemplateServiceImpl.installRedisOnMachine:552`).

**Bootstrap = three things the adaptor does for every VM**

| # | Mechanism | Content |
|---|---|---|
| 1 | cloud-init user-data (`CloudInitUserData`, Base64) | `#cloud-config`: create group & user `{{SSH_USER}}` with uid/gid `{{SSH_UID}}` (400, via `groups:` + `primary_group:`), `sudo` without password; **password mode only**: `ssh_pwauth: true`, `lock_passwd: false`, `chpasswd: { expire: false, list: ... }` (compatible with CentOS 7.9 cloud-init 19.x and Ubuntu 22.04+), write `/etc/ssh/sshd_config.d/99-cachecloud.conf` + update `/etc/ssh/sshd_config` (`PasswordAuthentication yes`) and restart `ssh`/`sshd`; **keypair mode only**: `ssh_authorized_keys: [{{SSH_PUBLIC_KEY}}]` (password auth untouched/disabled); `runcmd`: `vm.overcommit_memory=1`, THP off, create `/opt/cachecloud/{conf,data,logs}`, `/tmp/cachecloud` and `/data/redis` all owned by `{{SSH_USER}}`. Full host init (`cachecloud-init.sh`, Redis installs, version management) remains CacheCloud's manual/after step, exactly as today |
| 2 | security group `cachecloud-redis-sg` per VPC, idempotent | ingress tcp/22 from `allow-ssh-cidrs` (defaults to the ops host `/32`); ingress tcp/6379–65535 from `allow-redis-cidrs` (ops host + application CIDRs — Redis, sentinel, cluster bus, migrations); ingress all from the subnet CIDR; egress all |
| 3 | SSH readiness probe | after the cloud reports `RUNNING`, `SshProbe` tries `privateIp:22` each poller tick (≤ `ssh-probe-timeout-minutes`); only then `CREATE_VM` becomes `SUCCESS` |

On Alibaba Cloud the `RunInstances.Password` parameter is not used for the CacheCloud user (per-image complexity rules); on AWS, Linux AMIs ship with password SSH disabled, which the user-data re-enables.

**Key pair strategy.** CacheCloud keeps its identity model: **one global, prepared key pair** — the private key stays on the cachecloud-web host, the public key is handed to the adaptor (`cpa.bootstrap.ssh-public-key`, env `CPA_BOOTSTRAP_SSH_PUBLIC_KEY` = `id_rsa.pub`). The adaptor never generates, receives or stores a private key; it *imports* the public key so the cloud puts it where CacheCloud needs it. The login user is always `cachecloud.machine.ssh.name` (`cachecloud.public.user.name` is loaded into `ConstUtils.PUBLIC_USERNAME` but never used by the SSH code).

| Option | Verdict | Why |
|---|---|---|
| **A. CacheCloud's global public key: imported as a provider key pair + injected via cloud-init** | **chosen** | no change to cachecloud-web's SSH layer; the private key never leaves its host; identical on both clouds; rotation is a CacheCloud-side procedure |
| B. Provider key pair only (bind `KeyName`, log in as the cloud's default user) | rejected | CacheCloud must log in as `cachecloud-open` (uid 400, `/opt/cachecloud` ownership), not `root`/`ec2-user`/`ubuntu`; the user has to be created by user-data anyway |
| C. Per-VM / per-credential ephemeral key pairs created by the SDK (`createKeyPair` returns the private key once) | rejected in v1 | cachecloud-web's SSH layer is single-identity (`SSHMachineInfo` pool key from `ConstUtils.USERNAME/PASSWORD/SSH_AUTH_TYPE/PUBLIC_KEY_PEM`; per-machine `ssh_user/ssh_passwd` columns are unused; `PortGenerator` uses the globals) — per-host keys need per-host private-key storage + changes to `SSHTemplate`, the pool factory, `PortGenerator`, `BaseTask.checkMachineConnect` and every SSH caller, and private keys would transit the adaptor API. Revisit only with an SSH-CA / per-host identity redesign (as `cloud-redis-manager` does) |

**Key format (verified against cachecloud-web).** The private key is loaded with Apache MINA sshd 2.9.2's `KeyPairResourceLoader` (`SSHClient.java:69`, `SSHSessionPooledObjectFactory.java:54`), which parses OpenSSH-format and PEM **RSA / ECDSA** keys; **ed25519 is not supported** — `sshd-core` declares `net.i2p.crypto:eddsa` as optional and `cachecloud-web` does not include it. Use RSA: `ssh-keygen -t rsa -b 4096` (add `-m PEM` if loading fails). No `ServerKeyVerifier` is configured in cachecloud-web (MINA's default accepts the server key), which is why disposable dev containers with fresh host keys on reused IPs do not break it; manual `ssh` needs `StrictHostKeyChecking=no` or `ssh-keygen -R`.

```mermaid
sequenceDiagram
  autonumber
  participant O as operator
  participant CW as cachecloud-web host
  participant A as adaptor
  participant P as provider (AWS / Alibaba Cloud)
  participant VM as new VM
  O->>CW: ssh-keygen -t rsa -b 4096 (once); /opt/ssh/id_rsa(.pub)
  O->>A: CPA_BOOTSTRAP_SSH_PUBLIC_KEY=<id_rsa.pub>, cpa.bootstrap.ssh-mode=keypair
  A->>P: describeKeyPairs / DescribeKeyPairs(KeyPairFingerprint)
  alt absent
    A->>P: importKeyPair / ImportKeyPair(KeyPairName=cachecloud-web, PublicKeyBody)
  else same fingerprint
    Note over A: reuse
  else name exists with a different key
    Note over A: use cachecloud-web-<fp8> (never overwrite)
  end
  A->>P: runInstances(KeyName / KeyPairName = cachecloud-web, UserData = cloud-init)
  P->>VM: default user gets the key (root / ec2-user) — not used by CacheCloud
  P->>VM: cloud-init: create cachecloud-open (uid 400), authorized_keys = CPA_SSH_PUBLIC_KEY, dirs, sshd
  A->>VM: TCP probe :22
  CW->>VM: ssh -i /opt/ssh/id_rsa cachecloud-open@ip  (existing SSHTemplate, nothing changes)
```

**Rules**
- `SshKeyPairService.ensure(c, regionId)` runs before every `runInstances` (cached per credential + region); `RunVmRequest.sshKeyPairName` carries the resolved name; `cloud_vm.extra_json.sshKeyPairName` + `sshKeyFingerprint` record what was bound.
- Name resolution: `cpa.bootstrap.key-pair-name` (default `cachecloud-web`); if that name exists with a different fingerprint → `cachecloud-web-<first 8 hex of sha256(publicKeyBody)>`; existing key pairs are **never overwritten or deleted**. Fingerprint = the provider's (`KeyFingerprint` / `KeyPairFingerprint`, MD5) where offered, else sha256 of the body.
- `cpa.bootstrap.import-key-pair=false` → user-data only (no provider call).
- Password mode with a public key configured: the pair is still imported and bound (harmless; enables console login). Without any public key (local dev): Alibaba Cloud requires an explicit credential on `RunInstances` (`Password`/`KeyPairName`/`PasswordInherit`; verify) → a random 24-char `Password` is generated for that request and **discarded**; AWS needs nothing.
- Logging: fingerprints only; the public key is treated like config (never echoed in responses).
- Docker mode: no provider key pair; the entrypoint writes `authorized_keys` from `CPA_SSH_PUBLIC_KEY` (§3.12).

**Rotation (CacheCloud-side; no adaptor change)**: 1) `ssh-keygen -t rsa -b 4096 -f /opt/ssh/id_rsa.new` on the cachecloud-web host; 2) set `CPA_BOOTSTRAP_SSH_PUBLIC_KEY` to the new `.pub`, restart the adaptor (a versioned pair `cachecloud-web-<fp8>` is imported automatically); 3) new VMs get the new key; 4) existing VMs: `cachecloud-web` appends the new public key over SSH (`machineCenter.executeShell(ip, "echo '<pub>' >> ~cachecloud-open/.ssh/authorized_keys")`, optional `CloudVmSshKeyRolloutTask`), then swap `id_rsa` → `id_rsa.new`, then remove the old key from the VMs; 5) delete the old provider key pair by hand once no VM references it. `cachecloud.ssh.auth.type` stays `2` throughout.

**Local dev.** Zero-config default is **password mode** (cachecloud-web's seeded local `system_config`: `cachecloud.ssh.auth.type=1`, `cachecloud-open`/`cachecloud-open`). To exercise the key path locally: a **dedicated RSA dev key** (`ssh-keygen -t rsa -b 4096 -f ~/.ssh/cachecloud-dev -N ""` — never the production key), cachecloud-web config page `cachecloud.ssh.auth.type=2` + `cachecloud.public.key.pem=<path of the private key on the host running cachecloud-web>`, adaptor `cpa.bootstrap.ssh-mode=keypair` + `CPA_BOOTSTRAP_SSH_PUBLIC_KEY`, restart both, re-create the containers (existing ones keep their `authorized_keys`).

### 3.18 `operation` — asynchronous jobs and long polling

| Class | Responsibility | Key members |
|---|---|---|
| `OperationService` | create/track operations, concurrency guard | `submit(action, draft, syncPart)`, `get`, `page`, `markSuccess/markFailed`, `hasRunning(resourceType, resourceId)` |
| `OperationAction` | enum | `CREATE_VM, START_VM, STOP_VM, REBOOT_VM, DELETE_VM, CREATE_VPC, DELETE_VPC, CREATE_SUBNET, DELETE_SUBNET`; carries `resourceType`, `targetStatus` (`RUNNING` / `STOPPED` / `TERMINATED` / `AVAILABLE`), `polledOnCreate` (false for `REBOOT_VM`) |
| `OperationPoller` | `@Scheduled(fixedDelayString="${cpa.operation.poll-interval-ms:10000}") poll()` | algorithm below; wakes long pollers through `OperationWaitRegistry` |
| `OperationWaitRegistry` | long-poll waiters | `ConcurrentHashMap<Long, Set<DeferredResult<…>>>`; `register(opId, DeferredResult)`; `complete(opId, op)`; `onTimeout` → 200 with the current (running) operation; bounded by `cpa.operation.wait-max-seconds` (30) |
| `OperationController` | `/v1/operations/**` | `GET /{id}?waitSeconds=`, `GET ?ids=&waitSeconds=&waitFor=any\|all` or `?status&resourceType&resourceId&page&size` |

**`submit()`**: `hasRunning(resource)` (checks running operations matching `(resource_type, resource_id)` and, for `VM`, whether `cloud_vm.create_operation_id` is still `RUNNING`) → 409 `CONFLICT` → insert `PENDING` → run the synchronous part → `ProviderException` → mark `FAILED`, rethrow as 422 → else back-fill `resource_id` (single resource; `NULL` for batch `CREATE_VM` where `cloud_vm.create_operation_id` links the batch), set `RUNNING` (`SUCCESS` immediately when `polledOnCreate=false`) → return.

**Waiting model.** The operation row is the async job and the poller drives it. `GET /v1/operations/{id}` is a short poll by default; with `waitSeconds` (≤ 30) it becomes a **long poll** implemented with Spring MVC's servlet-async `DeferredResult`, so no Tomcat thread is held while waiting — the same long-poll-with-wake-hook pattern `cloud-redis-manager` uses for its claim endpoint.

```mermaid
sequenceDiagram
  participant C as caller (cachecloud-web task)
  participant CT as OperationController
  participant R as OperationWaitRegistry
  participant P as OperationPoller
  C->>CT: GET /v1/operations/42?waitSeconds=30
  CT->>CT: read operation 42 → RUNNING
  CT->>R: register(42, DeferredResult(30 s))   // register first …
  CT->>CT: re-read operation 42                // … then re-check (closes the race with a completion in between)
  Note over CT: terminal meanwhile → complete immediately
  P->>P: poll() → operation 42 SUCCESS
  P->>R: complete(42, op)
  R-->>C: 200 { operation, status: SUCCESS }    // or 200 with status RUNNING on timeout; 404 for unknown ids
```

Rules: register-then-recheck avoids lost wake-ups; a long-poll response is always 200 with the operation (callers decide by `status`); `waitFor=all` returns when every id is terminal (used by `CloudVmReleaseTask`, one operation per VM); the client read timeout must exceed `waitSeconds` (cachecloud-web uses 45 s); reverse proxies need idle timeouts above 30 s; the poller period is the latency floor (2 s in docker mode). Webhooks/callbacks to `cachecloud-web` and SSE/WebSocket stay out of v1 — the adaptor must not call back, and the HMAC channel stays request/response.

**`OperationPoller.poll()`**
```
1. ops = dao.findRunning(50)                                  // ORDER BY update_time
2. for op whose credential is STS_TOKEN and expired:           markFailed(op, CREDENTIAL_EXPIRED); continue
3. groups = ops.groupBy(credentialId, regionId)                // one cloud call per group
4. for each group:
     targetVms = batch CREATE_VM: cloudVmDao.selectByCreateOperationId(op.id);
                 single-VM ops:   op.resourceId
     vms = provider.listInstances(credential, region, VmFilter(all instanceIds in group))   // throttling → skip the group this tick
     for op in group:
         CREATE_VM            : update every VM row in batch (status, ip, cpu, mem, disk);
                                done when EVERY VM in batch has status == RUNNING (+ sshProbe.open unless disabled)
         START_VM             : update VM; done when vm.status == RUNNING
         STOP_VM              : update VM; done when vm.status == STOPPED
         DELETE_VM            : done when vm == null or TERMINATED → cloud_vm.status = TERMINATED
         CREATE_VPC/SUBNET    : done when Available;  DELETE_VPC/SUBNET: done when gone
         done      → markSuccess(op); clear cloud_vm.target_status for op's VMs; OperationWaitRegistry.complete(op)
         age > timeout-minutes → markFailed(op, TIMEOUT, last provider message)   // age = now − create_time
         else      → dao.touch(op)
```

---

## 4. Data design

### 4.1 ER diagram

```mermaid
erDiagram
    CLOUD_CREDENTIAL ||--o{ CLOUD_VPC : "credential_id"
    CLOUD_CREDENTIAL ||--o{ CLOUD_SUBNET : "credential_id"
    CLOUD_CREDENTIAL ||--o{ CLOUD_VM : "credential_id"
    CLOUD_CREDENTIAL ||--o{ CLOUD_OPERATION : "credential_id"
    CLOUD_CREDENTIAL ||--o{ CLOUD_LAUNCH_SETTING : "credential_id"
    CLOUD_VPC ||--o{ CLOUD_SUBNET : "vpc_id (cloud id)"
    CLOUD_VPC ||--o{ CLOUD_VM : "vpc_id"
    CLOUD_SUBNET ||--o{ CLOUD_VM : "subnet_id"
    CLOUD_OPERATION }o--o{ CLOUD_VM : "resource_id (single) / create_operation_id (batch)"
    CLOUD_CREDENTIAL ||--o{ CLOUD_AUDIT_LOG : "resource_id"
```

Cross-schema link (logical only, no FK): `cloud_vm.private_ip` ⇄ `cachecloud_open.machine_info.ip` (owned by `cachecloud-web`).

### 4.2 Tables
DDL lives in `cloud-provider-adaptor/sql/1.0.sql` (reproduced in plan §6). Changes after `1.0` ship go into new `sql/1.<n>.sql` scripts:
- `cloud-provider-adaptor/sql/1.1.sql` (Milestone M7 — GCP support): widens `cloud_credential.access_key_secret` to `TEXT` (encrypted GCP Service Account JSON is ~3.2 KB; `TEXT` avoids MySQL `utf8mb4` 65535-byte inline row-size limits), `cloud_vm.instance_id` to `VARCHAR(128)`, and `cloud_operation.resource_id` to `VARCHAR(128)` (GCP `<zone>/<instanceName>` canonical IDs up to 90 chars).

| Table | Purpose | Key columns | Indexes |
|---|---|---|---|
| `cloud_credential` | one cloud identity | `name`, `provider_code`, `auth_type`, `access_key_id`, `access_key_secret`, `security_token` (all `v1:` ciphertext), `token_expiration`, `role_arn`, `role_session_name`, `external_id`, `role_session_duration_seconds`, `session_policy_json`, `base_source`, `secret_fingerprint`, `account_alias`, `identity_arn`, `status`, `last_verify_time/ok/message` | PK `id`; UK `name`; idx `secret_fingerprint` |
| `cloud_vpc` | VPCs known to the adaptor | `credential_id`, `provider_code`, `region_id`, `vpc_id`, `vpc_name`, `cidr_block`, `is_default`, `status`, `managed` | UK (`provider_code`,`region_id`,`vpc_id`) |
| `cloud_subnet` | subnets (vSwitch) | `credential_id`, `provider_code`, `region_id`, `zone_id`, `vpc_id`, `subnet_id`, `subnet_name`, `cidr_block`, `available_ip_count`, `status`, `managed` | UK (`provider_code`,`region_id`,`subnet_id`); idx `vpc_id` |
| `cloud_vm` | VMs | `credential_id`, `provider_code`, `region_id`, `zone_id`, `instance_id` (`DEFAULT NULL` until back-filled), `create_operation_id` (links batch `CREATE_VM`), `instance_name`, `instance_type`, `image_id`, `vpc_id`, `subnet_id`, `private_ip`, `public_ip`, `status`, `target_status`, `charge_type`, `cpu`, `memory_gb`, `disk_gb`, `os_type`, `placement_role` (`PRIMARY\|REPLICA\|SENTINEL\|ANY`), `host_pool_status`, `managed`, `extra_json` | UK (`provider_code`,`region_id`,`instance_id`); idx `private_ip`; idx `status`; idx `create_operation_id`; idx (`zone_id`,`placement_role`) |
| `cloud_operation` | async operations | `credential_id`, `provider_code`, `region_id`, `resource_type`, `resource_id` (`NULL` for multi-VM `CREATE_VM`), `action`, `status`, `target_status`, `provider_request_id`, `provider_task_id`, `request_json`, `result_json`, `error_code`, `error_message`, `created_by`, `finish_time` | idx `status`; idx (`resource_type`,`resource_id`) |
| `cloud_launch_setting` | runtime launch defaults per credential, region & role | `credential_id`, `provider_code`, `region_id`, `role_scope` (`DEFAULT\|DATA\|SENTINEL`), `instance_type`, `image_id`, `zone_id`, `subnet_id`, `zone_plan_json`, `system_disk_gb`, `data_disk_gb`, `updated_by` | UK (`credential_id`,`region_id`,`role_scope`) |
| `cloud_audit_log` | credential & launch-setting audit | `client_key`, `action`, `resource_type`, `resource_id`, `detail`, `client_ip`, `request_id` | idx (`resource_type`,`resource_id`,`create_time`) |

Conventions: `utf8mb4`, InnoDB; `create_time`/`update_time` with `CURRENT_TIMESTAMP`; timestamps are `datetime` in the JVM timezone (`Asia/Shanghai`). `managed`: 1 = created by the adaptor (deletable), 0 = adopted (read-only). `request_json` never contains secrets or user-data.

### 4.3 MyBatis statements

| Mapper | Statements |
|---|---|
| `CloudCredentialDao.xml` | `insert`, `updateSelective`, `selectById`, `selectByIds`, `selectPage`, `countPage`, `selectByFingerprint`, `updateVerifyResult`, `deleteById` |
| `CloudAuditLogDao.xml` | `insert`, `selectPage` |
| `CloudVpcDao.xml` | `upsert`, `selectById`, `selectByCloudId`, `selectPage`, `deleteById` |
| `CloudSubnetDao.xml` | `upsert`, `selectById`, `selectByCloudId`, `selectPage`, `deleteById` |
| `CloudVmDao.xml` | `insert`, `upsert`, `updateSelective`, `updateStatusByIds`, `updateSpec`, `updateHostPoolStatus`, `selectById`, `selectByIds`, `selectByCreateOperationId`, `selectByPrivateIp`, `selectByCloudId`, `selectPage`, `countPage`, `deleteByIds` |
| `CloudLaunchSettingDao.xml` | `upsert`, `selectByKey(credentialId, regionId, roleScope)`, `selectByCredentialAndRegion`, `deleteByCredentialId` |
| `CloudOperationDao.xml` | `insert`, `updateStatus`, `touch`, `selectById`, `selectRunning(limit)`, `selectPage`, `countRunningByResource`, `isRunning(id)` |

All writes use explicit column lists; no `select *`; `#{}` parameters only; `map-underscore-to-camel-case` on.

---

## 5. API design

### 5.1 Conventions
- Base `http://127.0.0.1:8081/v1/...` (loopback in production), JSON UTF-8, ISO-8601 dates.
- Envelope `{ success, code, message, data, requestId }`; `message` is Chinese and safe to show operators.
- Pagination `page` (1-based) / `size` (≤ 200). Asynchronous endpoints return **202 Accepted** with an Operation.
- Error codes: `ErrorCode` in §3.3; `PROVIDER_ERROR` carries `data = {providerCode, providerErrorCode, providerMessage, providerRequestId}`; validation carries the full list of problems (§3.7); `VPC_MISMATCH` carries target and home ids (§3.16).
- Actuator and swagger paths bypass authentication; the actuator port (8889) is expected to be firewalled.

### 5.2 Authentication
Every `/v1/**` request carries `X-CPA-Access-Key`, `X-CPA-Timestamp` (epoch seconds), `X-CPA-Nonce` (UUID), `X-CPA-Signature`:
```
stringToSign = METHOD + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + lowerHex(SHA-256(body))   // path = URI without query; empty body → SHA-256 of empty input
signature    = Base64(HMAC-SHA256(secretKey, stringToSign))
```
Window ±`cpa.security.clock-skew-seconds` (300); nonces single-use per client within 2 × window; optional `allowed-cidrs`. Even on loopback HMAC is verified (defense in depth, and the only way to attribute actions to a client key). Note: query strings are intentionally excluded from `stringToSign` in v1 (callers strip `?…` before signing); this assumes co-located loopback in production, and split deployments must terminate TLS.

### 5.3 Endpoints

**Providers, metadata, prices**

| Method | Path | Request | Response `data` |
|---|---|---|---|
| GET | `/v1/providers` | — | `[{code, name, authTypes}]` (`aliyun` 阿里云, `aws` AWS, plus `docker`/`mock` when enabled) |
| GET | `/v1/credentials/{id}/regions` | — | `[{regionId, regionName}]` |
| GET | `/v1/credentials/{id}/regions/{regionId}/zones` | — | `[{zoneId, zoneName, regionId}]` |
| GET | `/v1/credentials/{id}/regions/{regionId}/specs` | `zoneId` | `[{instanceType, cpu, memoryMb, memoryGb, arch, family, category, availableInZone, eligible, ineligibleReason, hourlyPrice, monthlyEstimate}]`, sorted by cpu/memory/name |
| GET | `/v1/credentials/{id}/regions/{regionId}/images` | `osType` | `[{imageId, imageName, osType, osVersion, arch}]` |
| GET | `/v1/launch-settings` | `credentialId, regionId, roleScope?` (`DEFAULT\|DATA\|SENTINEL`) | `{settings[], effective, rules:{minVcpu, allowArm64, allowedFamilies[]}}` |
| PUT | `/v1/launch-settings` | `{credentialId, regionId, roleScope, instanceType?, imageId?, zoneId?, subnetId?, zonePlan?, systemDiskGb?, dataDiskGb?}` | saved `LaunchSettingVO` (validated on save against live catalog + `VmRules`; 400 with full problem list on invalid value; audited) |
| POST | `/v1/prices/reload` | — | `{entries, currency}` (re-reads `cpa.price-table-file`) |

**Credentials**

| Method | Path | Request | Response `data` |
|---|---|---|---|
| GET | `/v1/credentials` | query `providerCode, authType, page, size` | `PageResult<CredentialVO>` (writes a VIEW audit row) |
| GET | `/v1/credentials/{id}` | — | `CredentialVO` |
| POST | `/v1/credentials?verify=true` | body per auth type (below) | `{id, externalId?}` |
| PUT | `/v1/credentials/{id}?verify=true` | same shape, all optional (`null` secret = unchanged) | `{id}` |
| DELETE | `/v1/credentials/{id}` | — | `{id}` (409 when referenced) |
| POST | `/v1/credentials/{id}/verify` | — | `{ok, identity:{accountId,userId,arn}, message}` |
| POST | `/v1/credentials/{id}/reset` | — | `{id}` (evicts clients / assumed-role sessions) |
| GET | `/v1/credentials/{id}/assume-role-template` | — | `{providerCode, trustPolicy, permissionPolicy, commands[]}` (`ASSUME_ROLE` only) |

Request bodies (one per `authType`):
```json
{"name":"aliyun-prod","providerCode":"aliyun","authType":"AK_SK","accessKeyId":"…","accessKeySecret":"…","accountAlias":"…"}
{"name":"aws-temp","providerCode":"aws","authType":"STS_TOKEN","accessKeyId":"…","accessKeySecret":"…","securityToken":"…","tokenExpiration":"2026-12-01T14:34:41+08:00"}
{"name":"customer-a","providerCode":"aws","authType":"ASSUME_ROLE","baseSource":"RUNTIME","roleArn":"arn:aws:iam::112233445566:role/cachecloud-provider","roleSessionName":"cachecloud-provider-adaptor","externalId":"…","roleSessionDurationSeconds":3600,"sessionPolicy":"{…}"}
{"name":"aliyun-role","providerCode":"aliyun","authType":"ASSUME_ROLE","baseSource":"STORED","accessKeyId":"…","accessKeySecret":"…","roleArn":"acs:ram::1234567890:role/cachecloud-provider"}
{"name":"self","providerCode":"aws","authType":"RUNTIME_IDENTITY"}
```
`CredentialVO`: `{ id, name, providerCode, authType, baseSource, accessKeyIdMasked, roleArnMasked, externalIdMasked, roleSessionName, roleSessionDurationSeconds, tokenExpiration, expiresSoon, accountAlias, identityArn, lastVerifyTime, lastVerifyOk, lastVerifyMessage, status, createTime, updateTime }`.

**VPC / subnet**

| Method | Path | Request | Response `data` |
|---|---|---|---|
| GET | `/v1/vpcs` | `credentialId, regionId, vpcId, page, size` | `PageResult<VpcVO>` |
| POST | `/v1/vpcs/sync` | `{credentialId, regionId}` | `{synced, adopted}` |
| POST | `/v1/vpcs` | `{credentialId, regionId, name, cidrBlock, description?}` | **202** Operation (refused in strict network mode) |
| DELETE | `/v1/vpcs/{id}` | — | **202** Operation |
| GET | `/v1/subnets` | `credentialId, regionId, vpcId, zoneId, page, size` | `PageResult<SubnetVO>` |
| POST | `/v1/subnets/sync` | `{credentialId, regionId, vpcId?}` | `{synced, adopted}` |
| POST | `/v1/subnets` | `{credentialId, regionId, zoneId, vpcId, name, cidrBlock}` | **202** Operation |
| DELETE | `/v1/subnets/{id}` | — | **202** Operation |

**VMs, operations, local mode**

| Method | Path | Request | Response `data` |
|---|---|---|---|
| POST | `/v1/vms/estimate` | `CreateVmRequest` (fields optional where defaulted; includes `vpcId`, `subnetId`, `imageId`, `zonePlan`/`zoneSubnets`, disk sizes so `NetworkGuard`, `ZonePlanner` and `LaunchRequestValidator` run identically to `POST /v1/vms`) | `{spec, zoneAssignments:[{slotIndex, placementRole, shardIndex, zoneId, subnetId}], projectedMonthlyCost}` — no side effects |
| POST | `/v1/vms` | `CreateVmRequest` (below) | **202** `{id, action, status, vmIds[], targetStatus, …}` |
| GET | `/v1/vms` | `credentialId, regionId, zoneId, placementRole, status, ip, hostPoolStatus, page, size` | `PageResult<VmVO>` |
| GET | `/v1/vms/{id}` | `refresh?` | `VmVO` |
| GET | `/v1/vms/by-ip/{ip}` | — | `VmVO` |
| POST | `/v1/vms/sync` | `{credentialId, regionId}` | `{synced, adopted, terminated}` |
| POST | `/v1/vms/{id}/start` · `/stop` · `/reboot` | `{force?}` | **202** Operation |
| POST | `/v1/vms/{id}/delete` | `{force?, releaseDisks?}` | **202** Operation (409 when `REGISTERED` without force) |
| PUT | `/v1/vms/{id}/host-pool` | `{status: REGISTERED\|REMOVED}` | `VmVO` |
| GET | `/v1/operations/{id}` | `waitSeconds?` (0–30) | Operation (200 also when still running; 404 unknown) |
| GET | `/v1/operations` | `ids=` + `waitSeconds` + `waitFor=any\|all`, **or** `status, resourceType, resourceId, page, size` | `List<Operation>` / `PageResult<Operation>` |
| GET · POST | `/v1/local/status` · `/v1/local/reset` | — | docker mode only (§3.12) |

`CreateVmRequest`: `{ credentialId, regionId, zoneId?, subnetId?, zoneSubnets?: [{zoneId, subnetId}], zonePlan?: {primaryZoneId, primarySubnetId, replicaZoneIds[], replicaSubnetIds[], replicasPerPrimary?, affinityMode?}, placementRole? (PRIMARY|REPLICA|SENTINEL|ANY), affinityGroup?, instanceType? (null → selector), imageId (id or name), vpcId, securityGroupId?, count, namePrefix, chargeType, systemDiskGb?, dataDiskGb?, assignPublicIp?, sshMode?, osType?, tags }` — no key material; the key pair is the prepared global one (§3.17). Either `(zoneId, subnetId)`, `zoneSubnets[]`, or `zonePlan` must be provided.
`VmVO`: `{ id, credentialId, providerCode, regionId, zoneId, instanceId, instanceName, instanceType, imageId, vpcId, subnetId, privateIp, publicIp, status, targetStatus, chargeType, cpu, memoryGb, diskGb, osType, placementRole, hostPoolStatus, managed, createTime, updateTime }`.
`Operation`: `{ id, credentialId, providerCode, regionId, resourceType, resourceId, action, status, targetStatus, vmIds?, providerRequestId, providerTaskId, errorCode, errorMessage, createdBy, createTime, updateTime, finishTime }`.

---

## 6. Key flows

### 6.1 Create credential (verify-on-create)

```mermaid
sequenceDiagram
  autonumber
  participant C as cachecloud-web
  participant F as HmacAuthFilter
  participant CT as CredentialController
  participant S as CredentialService
  participant P as CloudProvider (aliyun / aws)
  participant DB as MySQL
  C->>F: POST /v1/credentials {authType:ASSUME_ROLE, roleArn, externalId}
  F->>F: verify signature, nonce, timestamp
  CT->>S: create(req, client)
  S->>S: validate per authType (400)
  S->>P: verifyCredential(c)  (GetCallerIdentity)
  P-->>S: CallerIdentity  (failure → 422, nothing persisted)
  S->>S: encrypt ak/sk/token, SecretFingerprint
  S->>DB: selectByFingerprint → duplicate? (409)
  S->>DB: insert cloud_credential (identity_arn saved)
  S->>S: evict CredentialClientRegistry / MetadataService caches
  S->>DB: insert cloud_audit_log CREATE
  S-->>C: 200 {id, externalId}
```

### 6.2 Client factory — auth type resolution

```mermaid
flowchart LR
  A[CloudCredential] --> B{authType}
  B -- AK_SK --> C1[static ak/sk]
  B -- STS_TOKEN --> C2[static ak/sk + session token\n(expiry enforced by adaptor)]
  B -- ASSUME_ROLE --> C3{baseSource}
  C3 -- STORED --> D1[StsAssumeRoleCredentialsProvider\nbase = static ak/sk]
  C3 -- RUNTIME --> D2[StsAssumeRoleCredentialsProvider\nbase = DefaultCredentialsProvider\n(AWS only)]
  B -- RUNTIME_IDENTITY --> C4[DefaultCredentialsProvider /\ncredentials-java default chain]
  C1 & C2 & D1 & D2 & C4 --> E[CredentialClientRegistry\ncache key = sha256(all secret fields)]
```

### 6.3 Create VM

```mermaid
sequenceDiagram
  autonumber
  participant C as cachecloud-web
  participant VS as VmService
  participant NG as NetworkGuard
  participant OS as OperationService
  participant BS as VmBootstrapService
  participant P as CloudProvider
  participant DB as MySQL
  C->>VS: POST /v1/vms {count:2, vpcId, subnetId, …}
  VS->>NG: check(vpcId, regionId) — strict: home VPC only
  VS->>VS: LaunchRequestValidator (all problems at once) → InstanceSpecSelector → ZonePlanner
  VS->>BS: SshKeyPairService.ensure, userData(sshMode), ensureSecurityGroup(vpc, subnetCidr)
  VS->>OS: submit(CREATE_VM, target=RUNNING)
  OS->>DB: countRunningByResource → none; insert cloud_operation PENDING
  loop i in 1..count
    VS->>DB: insert cloud_vm PENDING (instance_id=NULL, create_operation_id=opId)
  end
  VS->>P: runInstances(req, clientToken="cpa-op-<opId>-<zone>")   per zone group
  P-->>VS: [instanceId1, instanceId2]
  VS->>DB: back-fill instance_id; result_json={vmIds,instanceIds}; operation RUNNING
  VS-->>C: 202 Operation{status:RUNNING, vmIds:[..]}
```

### 6.4 Operation polling (CREATE_VM) and long-poll wake-up

```mermaid
sequenceDiagram
  autonumber
  participant S as Scheduler
  participant OP as OperationPoller
  participant R as OperationWaitRegistry
  participant CS as CredentialService
  participant P as CloudProvider
  participant SP as SshProbe
  participant DB as MySQL
  S->>OP: poll()
  OP->>DB: selectRunning(50)
  OP->>CS: loadDto(credentialId)  (expired STS → FAILED)
  OP->>P: listInstances(region, ids=[…])
  P-->>OP: [RUNNING ip=192.0.2.11, STARTING]
  OP->>DB: update cloud_vm status/ip/spec
  OP->>SP: isOpen(192.0.2.11, 22, 3000)
  SP-->>OP: true
  OP->>DB: markSuccess(op); cloud_vm.target_status=null
  OP->>R: complete(42, op) → any long-polling caller returns immediately
  Note over OP: STARTING instance: touch(op), next tick
```

### 6.5 Power actions and delete
Same shape as §6.3 with `STOP_VM` (target `STOPPED`), `START_VM` (target `RUNNING`), `DELETE_VM` (target `TERMINATED`; 409 when `host_pool_status=REGISTERED` without `force`; poller treats "gone" as `TERMINATED`), `REBOOT_VM` (not polled: `SUCCESS` once accepted).

### 6.6 VPC / subnet
`NetworkService.createVpc` → `NetworkGuard` → `OperationService.submit(CREATE_VPC, target=AVAILABLE)` → provider returns the id → row `cloud_vpc(managed=1, status=Pending)` → poller completes when `Available`.

### 6.7 Local dev loop (docker mode)
`POST /v1/vms` (docker credential, `vpc-local`/`subnet-devnet`) → `runInstances` = `docker run` with the bootstrap env → within one 2 s tick the poller sees `running` → SSH probe on `172.28.0.x:22` succeeds → `SUCCESS` → `cachecloud-web` registers the container and deploys Redis on it (integration design §12.1). Runbook: §12.2.

---

## 7. State machines

### 7.1 VM status (`cloud_vm.status`)

```mermaid
stateDiagram-v2
  [*] --> PENDING: runInstances accepted
  PENDING --> STARTING: cloud reports booting
  STARTING --> RUNNING: cloud reports running
  PENDING --> RUNNING
  RUNNING --> STOPPING: stop / delete
  STOPPING --> STOPPED: stopped
  STOPPING --> TERMINATING: delete accepted
  RUNNING --> TERMINATING: delete accepted (force)
  STOPPED --> STARTING: start
  STARTING --> STOPPING
  TERMINATING --> TERMINATED: gone / terminated
  TERMINATED --> [*]
  RUNNING --> RUNNING: reboot (no state change)
```
Any state may become `UNKNOWN` when the cloud reports something unmapped; `sync()` re-evaluates.

### 7.2 Operation status

| From | Event | To |
|---|---|---|
| — | inserted before the cloud call | `PENDING` |
| `PENDING` | cloud accepted the call | `RUNNING` |
| `PENDING` | `ProviderException` | `FAILED` (caller gets 422) |
| `PENDING` | action not polled (`REBOOT_VM`) | `SUCCESS` |
| `RUNNING` | resource reached `target_status` (+ SSH probe for `CREATE_VM`) | `SUCCESS` |
| `RUNNING` | age > `timeout-minutes` | `FAILED` (`TIMEOUT`) |
| `RUNNING` | credential expired (`STS_TOKEN`) | `FAILED` (`CREDENTIAL_EXPIRED`) |
| `SUCCESS` / `FAILED` | — | terminal |

### 7.3 `cloud_vm.host_pool_status`
`NOT_REGISTERED` → (`cachecloud-web` `PUT host-pool REGISTERED`) → `REGISTERED` → (`PUT host-pool REMOVED`, or `DELETE_VM` with `force`) → `REMOVED`. A `REMOVED` VM that is still `RUNNING` may transition back `REMOVED → REGISTERED` via `PUT host-pool REGISTERED` (re-registration). Only `REGISTERED` blocks `DELETE_VM` without force.

---

## 8. Key algorithms

| Algorithm | Design |
|---|---|
| HMAC verification (§3.4, §5.2) | constant-time compare on decoded bytes; nonce cache keyed `accessKey:nonce` so clients cannot block each other; timestamp checked before nonce to keep stale replays out of the cache |
| AES-256-GCM record format (§3.5) | `v1:` prefix for future migration (e.g. envelope encryption); IV never reused; equal plaintexts give different ciphertexts, hence duplicate detection by `SecretFingerprint` |
| Masking | `mask(value)`: first 4 + `****` + last 4 when length ≥ 12 (`LTAI****abcd`), else `****`; ARNs `arn:aws:iam::***1234:role/name`; `externalId` → `****` + last 4 |
| Poller grouping (§3.18) | one `listInstances(ids)` per `(credentialId, regionId)` group per tick; throttling skips the group for one tick; timeout measured from `create_time` |
| SSH probe (§3.17) | `Socket.connect(ip:22, 3 s)` once the cloud reports `RUNNING`, bounded by `ssh-probe-timeout-minutes`; false on any exception |
| cloud-init rendering (§3.17) | `#cloud-config` with `{{…}}` placeholders replaced by `String.replace`; mode-specific blocks; Base64 by the provider adapter; never logged |
| Launch rules (§3.7) | pure functions: selector chain, all-problems validator, zone round-robin, price table with "unknown → null" |
| Same-VPC rule (§3.16) | pure `NetworkGuard.check(target, home, allowed, mode)`; declared-vs-detected home network at startup |
| Key-pair name resolution (§3.17) | fingerprint compare, versioned fallback name, never overwrite |
| IP allocation, docker (§3.12) | lowest free address in `cpa-devnet` above `ip-start`, considering live rows and the network's actual assignments |
| Status mapping (§3.10) | pure mappers receiving the `OperationAction` where the cloud state is ambiguous |

---

## 9. Error handling

```mermaid
classDiagram
  class RuntimeException
  class CpaException{
    +ErrorCode code
    +String message
    +Object data
  }
  class ProviderException{
    +String providerCode
    +String providerErrorCode
    +String providerMessage
    +String providerRequestId
    +boolean throttling
  }
  RuntimeException <|-- CpaException
  RuntimeException <|-- ProviderException
```

| Situation | Handled in | Result |
|---|---|---|
| Bean-validation failure / launch rules | `GlobalExceptionHandler`, `LaunchRequestValidator` | 400 `INVALID_PARAM` with **all** problems |
| Malformed JSON | `GlobalExceptionHandler` | 400 |
| Duplicate credential / running operation / registered VM / referenced credential / `managed=0` delete | services → `CpaException(CONFLICT)` | 409 |
| Target VPC or region is not reachable from the ops host (production) | `NetworkGuard` | 409 `VPC_MISMATCH`, before any cloud call |
| Expired / expiring `STS_TOKEN` | `CredentialService.loadDto`, `VmService` | 409 `CREDENTIAL_EXPIRED` / `CREDENTIAL_EXPIRING` |
| Cloud API error (synchronous) | provider adapters → `ProviderException` | 422 `PROVIDER_ERROR` with provider details |
| Cloud API error (poller) | `OperationPoller` | operation `FAILED` with `error_code/message`; throttling → next tick |
| Unknown provider code | `CloudProviderRegistry` | 400 `INVALID_PARAM` |
| Startup: missing secrets / docker on non-local profile / home network missing or mismatching | `StartupValidator` | refuses to start |
| Unhandled exception | `GlobalExceptionHandler` | 500 `INTERNAL_ERROR`, stack logged with `requestId` |

Retry policy: no automatic retry of synchronous cloud calls (the caller decides; `ClientToken` makes `runInstances` retries safe). The poller retries until the operation timeout.

---

## 10. Security design

| Area | Design |
|---|---|
| Transport | HMAC-SHA256 on every request (§5.2), including loopback; plain HTTP like `cachecloud-web` — TLS termination is the reverse proxy's job if the adaptor is ever exposed beyond loopback (query strings are unsigned in v1, so split deployments require TLS) |
| Secrets at rest | AES-256-GCM per record; master key only from env `CPA_CREDENTIAL_ENCRYPT_KEY`; `v1:` prefix |
| Secrets in memory | decrypted only inside `CredentialService.loadDto` for one service call; `CloudCredential.toString` masks; no plaintext caching |
| Secrets in logs / responses | no bodies of `/v1/credentials/**`; no credential or request objects in log statements; `CredentialVO` masked; `request_json` carries no secrets or user-data |
| Log masking rules | `SecretMaskingConverter`（`%maskedMsg` / `%maskedEx`）按**显式有界的敏感键名清单**脱敏（JSON、带引号/无引号键值对、HTTP Header、SigV4 签名、AK 前缀、PEM 私钥块），不含正则回溯型兜底规则（避免 O(N²)）；`ya29.*` OAuth 令牌使用专用占位符 `***REDACTED_OAUTH_TOKEN***`，其余键名统一为 `***REDACTED***`；已脱敏的值不被二次覆盖 |
| Audit | `cloud_audit_log` for credential actions; `cloud_operation.created_by` for resource mutations |
| Cross-account roles | AWS `ExternalId` generated when omitted and mandatory for foreign-account ARNs (confused-deputy protection); `baseSource=RUNTIME` rejected on Alibaba Cloud; trust-policy template shows the exact condition |
| SSH keys (§3.17) | public keys only; provider key pairs created by *import*, never `createKeyPair`; never overwritten; fingerprints only in logs; private key stays on the cachecloud-web host |
| Network reachability (§3.16) | `enforce-mode=strict` in `online`; startup self-check of the home network; `VPC_MISMATCH` before any cloud call |
| Network exposure | `server.address=127.0.0.1` in `online`; actuator on a separate firewalled port; optional `allowed-cidrs`; outbound only to cloud APIs, MySQL and (dev) Docker |
| Bootstrap secrets | `CPA_BOOTSTRAP_SSH_PASSWORD` / `CPA_BOOTSTRAP_SSH_PUBLIC_KEY` from env; the password travels inside Base64 user-data once |
| Docker dev mode (§3.12) | refused on non-local profiles; dev-only bootstrap values via container env; only `cpa.managed=true` containers touched; fixed CLI argument vectors |
| Dependency hygiene | `log4j-api` excluded; `dependency:tree` review in phases 0/6/7 |
| Input limits | body ≤ 1 MiB; `count` ≤ 10; `size` ≤ 200; ARN / name / CIDR format checks; `#{}` SQL parameters only |

---

## 11. Configuration

All properties are under `cpa.*` except `server.*`. Secrets come from environment variables and are never written to yml.

**Server and API security**

| Property | Default | Description |
|---|---|---|
| `server.port` / `management.server.port` | 8081 / 8889 | application / actuator |
| `server.address` | `127.0.0.1` (`online`), `0.0.0.0` (`local`) | loopback-only in production (co-location) |
| `cpa.security.clock-skew-seconds` | 300 | HMAC timestamp window |
| `cpa.security.allowed-cidrs` | [] | optional client IP allow-list |
| `cpa.security.clients[]` | — (≥ 1) | `access-key`, `secret-key`, `name` |

**Credentials**

| Property | Default | Description |
|---|---|---|
| `cpa.credential.encrypt-key` | — (env `CPA_CREDENTIAL_ENCRYPT_KEY`) | Base64 32-byte master key |
| `cpa.credential.token-expiry-warn-minutes` | 15 | `expiresSoon` threshold for `STS_TOKEN` |
| `cpa.credential.default-role-duration-seconds` | 3600 | `ASSUME_ROLE` default |

**Providers and operations**

| Property | Default | Description |
|---|---|---|
| `cpa.provider.metadata-cache-minutes` | 10 | TTL for regions/zones/specs/images |
| `cpa.provider.default-timeout-ms` | 20000 | SDK connect / read timeout |
| `cpa.provider.aws.default-region` / `aws.sts-region` | us-east-1 | metadata calls / `StsClient` region |
| `cpa.provider.aws.image-owner-ids` | amazon,099720109477 | `describeImages` owners (adjust for cn partitions) |
| `cpa.operation.poll-interval-ms` | 10000 (2000 in `local`) | poller period — also the long-poll latency floor |
| `cpa.operation.timeout-minutes` | 30 | operation timeout from `create_time` |
| `cpa.operation.ssh-probe-enabled` / `ssh-probe-timeout-minutes` | true / 5 | readiness probe switch and bound |
| `cpa.operation.wait-max-seconds` | 30 | long-poll upper bound; proxies need larger idle timeouts |

**Launch rules and prices**

| Property | Default | Description |
|---|---|---|
| `cpa.vm.min-vcpu` | 2 | vCPU floor → `BELOW_FLOOR` |
| `cpa.vm.allow-arm64` | false | CacheCloud ships x86_64 Redis builds → `ARCH_NOT_ALLOWED` |
| `cpa.vm.allowed-families` | `{aliyun: [], aws: [], docker: []}` (empty = allow all) | optional instance family allowlist (e.g. `r7,g7` / `r6i,m6i`) → `FAMILY_NOT_ALLOWED` |
| `cpa.vm.default-instance-type` | `{aliyun: ecs.g7.large, aws: m6i.large, docker: dev-2vcpu-4gb}` | YAML fallback when no `cloud_launch_setting` row exists |
| `cpa.vm.min-disk-gb` / `max-disk-gb` | 10 / 2048 | disk sanity bounds |
| `cpa.price-table-file` | `classpath:price-table.json` | `{ "currency": "USD", "providers": { "aliyun": { "cn-hangzhou": { "ecs.g7.large": 0.7 } } } }` hourly; unknown → null；格式非法或条目缺 `providers` 节点时启动即失败 |

**Network reachability**

| Property | Default | Description |
|---|---|---|
| `cpa.network.enforce-mode` | `online`→`strict`, `test`→`warn`, `local`→`off` | same-VPC rule (§3.16) |
| `cpa.network.home.provider-code` / `region-id` / `vpc-id` / `private-ip` / `subnet-id` | — (first four mandatory in `strict`) | ops host network identity; `private-ip` seeds SG defaults |
| `cpa.network.allowed-vpcs` | [] | explicitly peered VPCs |
| `cpa.network.metadata-timeout-ms` | 1000 | instance-metadata self-check timeout |

**Bootstrap (SSH access, §3.17)**

| Property | Default | Description |
|---|---|---|
| `cpa.bootstrap.ssh-user` / `ssh-uid` | cachecloud-open / 400 | must equal `cachecloud.machine.ssh.name` / uid in `cachecloud-init.sh` |
| `cpa.bootstrap.ssh-mode` | password | `password` / `keypair`; must match `cachecloud.ssh.auth.type` |
| `cpa.bootstrap.ssh-password` | — (env) | must equal `cachecloud.machine.ssh.password` |
| `cpa.bootstrap.ssh-public-key` | — (env) | public half of CacheCloud's key (RSA) |
| `cpa.bootstrap.key-pair-name` / `import-key-pair` | cachecloud-web / true | provider key pair import (§3.17) |
| `cpa.bootstrap.allow-ssh-cidrs` / `allow-redis-cidrs` | `<home.private-ip>/32` | SG rules tcp/22 and tcp/6379–65535 |
| `cpa.bootstrap.security-group-name` | cachecloud-redis-sg | |

**Local modes**

| Property | Default | Description |
|---|---|---|
| `cpa.mock.enabled` | false | in-memory provider (§3.11) |
| `cpa.docker.enabled` | false (`true` in `application-local.yml`) | docker provider, dev-only (§3.12) |
| `cpa.docker.network` / `subnet-cidr` / `ip-start` / `zones` | cpa-devnet / 172.28.0.0/24 / 172.28.0.11 / `devnet-1,devnet-2` | local "VPC" + logical multi-AZ zones (`subnet-devnet-1`, `subnet-devnet-2`) |
| `cpa.docker.images` | cpa-dev-vm:ubuntu-22.04(ubuntu), cpa-dev-vm:debian-12(debian) | `image:tag(osType)` |
| `cpa.docker.instance-specs` | see §3.7 | `name(cpu,memoryMb,arch)` |
| `cpa.docker.disk-gb` / `stop-timeout-seconds` / `publish-debug-ports` / `cli-timeout-ms` | 40 / 5 / false / 30000 | |

---

## 12. Deployment and operations

### 12.1 Production topology — co-located on one VM

```mermaid
flowchart TB
  OPS["operators / browser"] -- ":8080 via LB/VPN" --> CW
  subgraph HOST["CacheCloud ops host — one VM inside the home VPC"]
    direction LR
    CW["cachecloud-web\n:8080 (UI/API)  :8888 actuator"]
    CA["cloud-provider-adaptor\n127.0.0.1:8081  127.0.0.1:8889 actuator"]
    CW -- "HTTP+JSON+HMAC over loopback" --> CA
  end
  CA -- "HTTPS 443 cloud APIs" --> CLOUD["Alibaba Cloud / AWS"]
  CW -- "SSH 22 + Redis ports" --> VMS["Redis hosts (VMs in the home VPC)"]
  CA -- "TCP 22 SSH probe" --> VMS
  VMS -- "wget Redis builds" --> REPO["Redis resource repository"]
```

- **Build**: `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -pl cloud-provider-adaptor clean package` → `target/cloud-provider-adaptor.jar` (fully executable).
- **Database**: schema + user from `sql/1.0.sql`; no Flyway/Liquibase in v1 (one script per version, like `cachecloud-web/sql/`).
- **Environment variables** (never in yml): `CPA_CREDENTIAL_ENCRYPT_KEY`, `CPA_CLIENT_CACHECLOUD_WEB_SECRET` (one per client), `CPA_BOOTSTRAP_SSH_PASSWORD` / `CPA_BOOTSTRAP_SSH_PUBLIC_KEY`; the clouds' ambient variables when `RUNTIME_IDENTITY` / `baseSource=RUNTIME` is used.
- **systemd**: `cloud-provider-adaptor.service` (`After=network.target`, `Restart=always`, `-Xmx512m`) and `cachecloud-web.service` (`After=cloud-provider-adaptor.service`, heap 2–4 GB) on the same VM; start order is a convenience, not a dependency.
- **Sizing**: the adaptor is idle between polls (≈ 300–500 MB RSS); size the host for `cachecloud-web` plus ~1 GB.
- **Required production config**: `cpa.network.home.*` (from the host's cloud identity), `cpa.network.enforce-mode=strict`, `server.address=127.0.0.1`; on `cachecloud-web`: `base-url: http://127.0.0.1:8081`, `home-vpc-id`.
- **Run**: `java -jar cloud-provider-adaptor.jar --spring.profiles.active=online`; health `curl :8889/actuator/health`; metrics `:8889/actuator/prometheus`.
- **Upgrade order**: adaptor first (API is `/v1`, backward compatible within a minor), then `cachecloud-web`; roll back in reverse.
- **Split deployment (exception)**: declare `cpa.network.home.*` from **cachecloud-web's** host, bind `server.address` to an internal interface, allow 8081 from the cachecloud-web host only, disable the SSH probe if the adaptor has no route to the VPC.

### 12.2 Local dev runbook — Docker containers as VMs

**Prerequisites**: Linux host (else run the adaptor and `cachecloud-web` as containers on `cpa-devnet`), Docker ≥ 20 with Compose, JDK 11, Maven. The developer's laptop is never a VM — only containers are.

```bash
# 1. build the dev VM image once (base recipe aligned with ~/ws/cloud-redis-manager/scripts/dev-hosts:
#    slim distro + openssh-server + sudo/wget/tar/curl/procps; entrypoint = cloud-init equivalent)
docker build -t cpa-dev-vm:debian-12 cloud-provider-adaptor/docker/dev-vm
docker build --build-arg BASE_IMAGE=ubuntu:22.04 -t cpa-dev-vm:ubuntu-22.04 cloud-provider-adaptor/docker/dev-vm
# 2. local stack: MySQL (both schemas), Redis for cachecloud-web, Redis-binary repository container (§12.3)
docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d
# 3. start the adaptor in local mode (profile local ⇒ cpa.docker.enabled=true; password mode matches cachecloud-web's seeded local config)
CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) CPA_CLIENT_CACHECLOUD_WEB_SECRET=dev CPA_BOOTSTRAP_SSH_PASSWORD=cachecloud-open \
  java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar --spring.profiles.active=local
#    key-mode variant (RSA only; dedicated dev key, never the production one):
#      ssh-keygen -t rsa -b 4096 -f ~/.ssh/cachecloud-dev -N ""
#      CPA_BOOTSTRAP_SSH_PUBLIC_KEY=$(cat ~/.ssh/cachecloud-dev.pub) java -jar … --spring.profiles.active=local --cpa.bootstrap.ssh-mode=keypair
#      and in cachecloud-web's config page: cachecloud.ssh.auth.type=2, cachecloud.public.key.pem=/home/<you>/.ssh/cachecloud-dev
# 4. smoke: providers, credential, one VM
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh GET /v1/local/status
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh POST /v1/vms \
  '{"credentialId":<local-docker id>,"regionId":"local","zoneId":"devnet-1","instanceType":"dev-2vcpu-4gb","imageId":"cpa-dev-vm:ubuntu-22.04","vpcId":"vpc-local","subnetId":"subnet-devnet","count":1,"namePrefix":"redis-dev-","chargeType":"PostPaid","osType":"ubuntu"}'
# → 202 operation; within ~2 s the VM is RUNNING at 172.28.0.11 and the SSH probe succeeds
ssh -o StrictHostKeyChecking=no cachecloud-open@172.28.0.11      # password: cachecloud-open (local default)
# 5. reset all VM containers the adaptor created (containers removed, cloud_vm rows marked TERMINATED; cpa-devnet stays for compose)
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh POST /v1/local/reset
```

Files owned by the docker mode: `docker/dev-vm/Dockerfile` + `entrypoint.sh`, `docker/docker-compose.yml` (MySQL, Redis, `cpa-dev-repo`, plus `networks.cpa-devnet` declared with `name: cpa-devnet`, `driver: bridge`, `subnet: 172.28.0.0/24` so compose creates it before the adaptor boots; `DockerCloudProvider.ensureNetwork` also creates it if the adaptor runs standalone), `docker/README.md` (this runbook).

### 12.3 Redis binaries for the local loop
`cachecloud-web` installs Redis by running `wget <repository.url><systemResource.dir>/<name>-make.tar.gz` **on the host** (`RedisConfigTemplateServiceImpl.installRedisOnMachine:561-562`, where `systemResource.dir` is `/redis`). In docker mode the host is a container, so the repository must be reachable from `cpa-devnet`: the compose file starts `cpa-dev-repo` (nginx, bind-mount `docker/repo/` → `/usr/share/nginx/html`) and the `system_resource` repository row (`type=1`) must point at `http://cpa-dev-repo` (no trailing `/redis`, to avoid a double `/redis/redis/` path). Put the `<name>-make.tar.gz` tarballs under `docker/repo/redis/`; the adaptor ships no Redis binaries.

### 12.4 Day-2 operations
- Rotate a client secret: update yml + restart. Rotate a cloud key: `PUT /v1/credentials/{id}` (verify-on-update). Evict assumed-role sessions: `POST /v1/credentials/{id}/reset`. Reload prices: `POST /v1/prices/reload`.
- Rotate the SSH key: §3.17 procedure.
- Emergency stop of polling: raise `cpa.operation.poll-interval-ms` (restart). Operations resume from `RUNNING` rows on boot.
- Logs: `logback-spring.xml` → `logs/cloud-provider-adaptor.log` (rolling) with `requestId` / `cpaClient` in the MDC pattern; the poller logs one summary line per tick when it did work.

### 12.5 Startup checklist
env present → DB reachable → schema present (table check in `StartupValidator`) → docker/local-mode and home-network rules satisfied → `GET /v1/providers` smoke call (provider beans are created lazily at first call).

---

## 13. Non-functional design

| NFR | Target / design |
|---|---|
| Latency (DB-backed endpoints) | p95 < 100 ms |
| Latency (cloud pass-through) | bounded by `default-timeout-ms` (20 s); metadata cached 10 min |
| Throughput | tens of requests per second; Tomcat default pool; long polls hold no thread |
| Operation completion | `CREATE_VM` → `SUCCESS` typically 1–3 min after the cloud reports `RUNNING` (poller 10 s + SSH probe); ~2 s in docker mode |
| Availability | single instance, restart-safe (all state in MySQL; operations resume on boot); an outage affects only cloud-VM features of `cachecloud-web` |
| Rate limits toward clouds | one `listInstances` per `(credential, region)` group per tick; TTL caches; back-off on throttling |
| Observability | request logs with `requestId` / `cpaClient`; actuator `health,info,metrics,prometheus`; audit table; operation history |
| Data retention | `cloud_operation` and `cloud_audit_log` kept as history; cleanup job out of scope v1 |
| Compatibility | Java 8 API only; CI JDK 1.8 |

---

## 14. Test design

**Unit tests** (JUnit 4 + Mockito; surefire enabled in this module only; no network, no database, no sleeps — `docs/ai-workflow/tdd-conventions.md`)

| Area | Test | Covers |
|---|---|---|
| security | `HmacSignerTest` | fixed vectors (shared with cachecloud-web's copy), expired timestamp, nonce reuse, tampered body/path, empty body |
| | `NonceCacheTest`, `HmacAuthFilterTest`, `CachedBodyRequestWrapperTest` | per-client nonce keying and expiry; every 401 reason, bypass list, CIDR allow-list, `cpa.client` attribute; body readable twice, size cap |
| crypto | `CredentialCipherTest`, `SecretFingerprintTest` | round trip, unique IVs, wrong key → `CpaException`, bad prefix; fingerprint stable / non-reversible |
| provider core | `CloudProviderRegistryTest`, `CredentialClientRegistryTest`, `MetadataServiceTest` | unknown code → 404; cache key changes on secret change, `evict` closes; TTL + `invalidate` |
| launch rules (§3.7) | `InstanceSpecSelectorTest` (ported matrix), `LaunchRequestValidatorTest`, `LaunchSettingServiceTest`, `ZonePlannerTest`, `PriceTableTest`, `InstanceCatalogServiceTest` | resolution chain (`request → roleScope → DEFAULT → YAML → cheapest`) and every error message; **all** problems in one call, image by id and name, arch mismatch, `allowedFamilies` (`FAMILY_NOT_ALLOWED`), disk boundaries, per-zone subnet matching (`subnet.zoneId == slot.zoneId`), `STRICT_ROLE_ZONE` primary/replica disjoint-zone check; `LaunchSettingService` save-time live validation rejects unknown/ineligible type without persisting, upserts valid per-role (`DATA`/`SENTINEL`/`DEFAULT`) rows + audit; `ZonePlan` primary/replica slot interleaving & subnet mapping + `zoneSubnets` round-robin; unknown price → null; availability filter, ordering, cache |
| provider adapters | `AwsModelMapperTest` / `AliyunModelMapperTest` | every status row with and without action context; arch fields, name-prefix fallback |
| | `AwsClientFactoryTest` / `AliyunClientFactoryTest` | provider type per `authType`, built without network |
| | `AliyunCloudProviderTest` / `AwsCloudProviderTest` (mocked SDK clients) | request construction per §3.10, `ProviderException` mapping, idempotent `ensureSecurityGroup` / `ensureSshKeyPair` |
| docker (§3.12) | `DockerModelMapperTest`, `IpAllocatorTest`, `DockerBootstrapTest`, `DockerCloudProviderTest` (`FakeDockerEngine`) | recorded `inspect`/`ps` fixtures; lowest free IP, exhaustion; env per ssh mode, argument-vector safety, missing image; run/stop/start/reboot/delete mapping, labels, `ensureNetwork`, non-local profile refusal |
| credential (§3.13) | `CredentialServiceTest`, `AuditLogServiceTest`, `AssumeRoleTemplateServiceTest` | validation matrix, masking, duplicate → 409, delete guard, `null`-keeps-old, verify-on-create persists nothing on failure, `STS_TOKEN` expiry guard (`== now`, `warn − 1`, `warn`), `reset` evicts; one masked audit row per action; templates contain `sts:ExternalId` |
| network / vm | `NetworkServiceTest`, `VmServiceTest` | sync upsert rules, `managed=0` delete → 409; count 0/11, non-PostPaid, subnet ∉ vpc, expiring credential, `REGISTERED` delete guard, sync status rules, host-pool write-back |
| | `SshProbeTest` | open / closed / timeout via a local `ServerSocket` on port 0; mock short-circuit |
| reachability (§3.16) | `NetworkGuardTest`, `InstanceMetadataDetectorTest` | off / warn / strict matrix, `VPC_MISMATCH` payload, `createVpc` refused, `createSubnet` allowed in home VPC, missing home → startup failure; recorded metadata fixtures, timeout → empty, declared-vs-detected verdicts |
| SSH (§3.17) | `SshKeyPairServiceTest`, `CloudInitUserDataTest` | import once and cache; same fingerprint → reuse; taken name → versioned, never overwritten; `import-key-pair=false`; fingerprint-only logging. User-data: placeholders, mode-specific blocks, key lands in the bootstrap user's `authorized_keys`, Base64 |
| operation (§3.18) | `OperationServiceTest`, `OperationPollerTest`, `OperationWaitRegistryTest`, `OperationControllerTest` (MockMvc async) | running-op guard → 409, `REBOOT_VM` not polled; create needs `RUNNING` + probe (unless disabled), timeout, delete-gone, expired credential, one call per group, wake-up on completion; register-then-recheck, timeout → 200 `RUNNING`, `waitFor=all`, `waitSeconds` > max → 400 |
| API | `*ControllerTest` (MockMvc standalone + `GlobalExceptionHandler`) | one test per endpoint: status code, envelope, 202 for async endpoints, validation payloads |

**Manual verification**: `cpa.mock.enabled=true` + `script/cpa-curl.sh` for API shape; the **docker local loop** (§12.2 and integration design §12.1) on every change to `vm`, `operation`, bootstrap or integration code; real-account smoke tests per provider and auth type (plan phases 6–7).

---

## 15. 契约变更（2026-12-03，全量代码审查驱动）

本节记录全量代码审查（`docs/work/cpa-full-code-review/code-review-01.md`）后**对外部契约有影响**的变更。实现细节见各包 `package-readme.md`。

### 15.1 SPI 与模型

| 变更 | 原因 |
|---|---|
| `CloudProvider.deleteInstance(credential, regionId, instanceId, releaseDisks, force)` | 旧签名无法表达「保留磁盘」「强制销毁」，`releaseDisks=false` 被静默忽略（磁盘照删）。AWS/GCP 无 `force` 语义，忽略并记录。 |
| `SecurityGroupSpec.intraCidr` → `intraCidrs: List<String>` | 多子网（多可用区）部署时只放开第一个子网网段，副本无法连主节点。 |
| `Image.rootDeviceName` / `RunVmRequest.rootDeviceName` | AWS 根盘设备名原先靠客户端传入的 `osType` 猜测，导致 `InvalidBlockDeviceMapping` 或根盘错挂；改为读取 AMI 的 `RootDeviceName`。 |
| `VmFilter.action: OperationAction`（可选） | 状态归一化需要区分「停止」与「正在删除」，否则删除中的虚机被记成 `STOPPING`，实例消失后被报成 `UNKNOWN`。 |
| `PriceTable` 价格表格式改为 `{"currency": "...", "providers": {...}}` | 原扁平结构没有币种维度，Aliyun（CNY）与 AWS/GCP（USD）混算成一个数字。`POST /v1/prices/reload` 返回 `{entries, currency}`。 |

### 15.2 HTTP API

| 端点 / 字段 | 变更 |
|---|---|
| `POST /v1/vms` | 新增可选 `idempotencyKey`（≤64 字符）。填写时，云厂商侧的幂等 token 由该 key 派生 ⇒ 重试不会重复创建实例；不填写时保持原有语义（调用方不得盲目重试）。 |
| `PUT /v1/launch-settings` | 语义由「全量覆盖」改为「补丁」：请求中**未出现**的字段保持原值，显式 `null` 表示清空。校验基于合并后的有效值。 |
| `DELETE /v1/vms/{id}` | `releaseDisks` / `force` 现在真正生效（此前只写进操作 JSON）。 |
| `POST /v1/vpcs` / `POST /v1/subnets` | 相同参数在短时间内重复提交时**复用原操作**（返回同一个 operation id），不再重复创建云资源；成功结果的复用窗口为 5 分钟。 |
| `POST /v1/credentials` | GCP OAuth2（`STS_TOKEN`）的指纹判别式改为 `oauth2:<projectId>:<sub>`：同项目下不同主体可各自创建，同一主体仍然 409。 |
| 错误码 | 新增 `METHOD_NOT_ALLOWED(405)`、`NOT_ACCEPTABLE(406)`、`UNSUPPORTED_MEDIA_TYPE(415)`；未知 provider code 由 400 改为 404 `NOT_FOUND`（属服务端配置缺口，不是参数错误）。 |
| 兜底异常 | Spring 的客户端错误异常保持 4xx，不再变成 500；未知路径返回统一信封（`ApiErrorAttributes`）。 |

### 15.3 行为与运行期约束

- **凭证写入与审计写入同一事务**（`@Transactional`）：审计失败时凭证变更一并回滚。
- **`strict` 网络模式要求宿主元数据可验证**：探测不到宿主元数据时**拒绝启动**（`docker`/`mock` 除外），不再降级为「信任声明」。
- **安全组与密钥对准备移入操作引擎**：`CREATE_VM` 失败会记录在该操作上（此前调用方拿到的错误没有可查询的操作行）。
- **`sshMode` 不再可由请求覆盖**：始终以运维配置 `cpa.bootstrap.ssh-mode` 为准；多行 `ssh-public-key` 按行拆分为多条 `authorized_keys` 记录。
- **同步不覆盖在途状态**：处于 `Pending`/`Deleting` 的网络资源不会被同步改写为 `Available`；**创建或删除**操作失败/超时都会把资源行标记为 `Failed`（不再停留在 `Deleting`）。
- **同步不夺取他凭证的 VPC/子网**：已归属其他凭证的行保持原归属。
- **`PENDING` 操作会被回收**：超过 `cpa.operation.timeout-minutes` 仍未推进的操作被标记 `FAILED(TIMEOUT)`，不再永久占用资源的操作锁。
- **删除前的引用检查在完成时复核**：`DELETE_VPC`/`DELETE_SUBNET` 完成时若仍有子网/虚机引用，操作失败且资源行保留，不再产生孤儿行。
- **`idempotencyKey` 重试的行级复用**：`POST /v1/vms` 携带同一 `idempotencyKey` 重试时，云厂商返回同一批实例 ID；适配器在回填 `instance_id` 命中 `uk_instance` 唯一键时**复用既有行**（删除本次新建的 `PENDING` 行），操作正常完成且不产生 500 或孤儿行；不带幂等键时的真实重复仍然报错。
- **GCP 防火墙规则改名需人工清理旧规则**：`intra` 规则名从 `<sg>-<vpcHash>-<purpose>` 改为 `<sg>-<vpcHash>-<hash8>-<purpose>`（修复长名截断冲突）。适配器的安全组是「缺失才创建、绝不修改」，因此升级后的部署会**新增**三条规则而旧的三条不会被删除，需要人工清理。
- **启动自检**：management 端口在 local/test profile 下绑定 `127.0.0.1`；local profile 不再内置默认 SSH 口令（缺失即启动失败）。
- **开发栈**：`docker/docker-compose.yml` 增加一次性 `db-upgrade` 服务应用 `sql/1.1.sql`；compose 容器固定地址（`.2/.3/.4`），避免与适配器的静态 IP 池冲突。
