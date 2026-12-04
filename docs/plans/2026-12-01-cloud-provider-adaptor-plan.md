# Cloud Provider Adaptor — Design & Implementation Plan

> **For the implementer:** Execute this plan task-by-task, phase by phase. Do not start a phase before the previous phase's verification steps pass. Nothing in this plan is implemented yet.

> **Detailed designs:** adaptor internals — `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` (classes, mappers, state machines, flows); `cachecloud-web` integration — `docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md` (host-pool mapping, task jobs, connectivity, failure handling). Where this plan and the design docs differ, the design docs win.

**Goal:** Build `cloud-provider-adaptor`, a standalone Spring Boot sub-project that exposes an HTTP API for cloud credential management, region/zone query, VPC/subnet management and VM lifecycle management (Alibaba Cloud + AWS), so that the existing CacheCloud host pool (`machine_info`) can be fed with ready-to-use Redis hosts.

**Architecture:** New Maven module (`jar`, parent `cachecloud-parent`, Java 8 / Spring Boot 2.2.9 / MyBatis, same as `cachecloud-web`). A provider-neutral `CloudProvider` SPI hides the two official SDKs; a `cloud_operation` table + background poller turns asynchronous cloud calls into pollable operations; credentials are AES-256-GCM encrypted at rest; every request is authenticated with an HMAC-SHA256 signature. `cachecloud-web` (phase 10) gets a thin Java client and a host-pool service that registers provisioned VMs via the existing `MachineDeployCenter.addMachine`.

**Tech stack:** Java 8, Spring Boot 2.2.9.RELEASE (web, validation, jdbc, actuator), MyBatis (`mybatis-spring-boot-starter` 2.1.4 pinned in this module for Boot 2.2 autoconfig compatibility; root manages 1.3.1) + HikariCP 3.3.1 + MySQL 8 driver, Lombok 1.18.30, Guava (caches), springfox 2.9.2 (API docs), JUnit 4 + Mockito (unit tests, this module only, surefire 2.22.2). Cloud SDKs: Alibaba Cloud OpenAPI SDK (`com.aliyun:ecs20140526`, `com.aliyun:vpc20160428`, `com.aliyun:credentials-java`) and AWS SDK for Java 2.x (`software.amazon.awssdk:ec2`, `sts`, `url-connection-client`).

---

## 0. Decisions already made (kickoff Q&A)

| Topic | Decision |
|---|---|
| Cloud providers in v1 | **Alibaba Cloud (ECS/VPC)** and **AWS (EC2/VPC)** |
| Cloud credential types | Besides static **AK/SK**, support **STS**: caller-supplied temporary credentials (`STS_TOKEN`: access key + secret + security/session token + expiration), **role assumption via STS** (`ASSUME_ROLE`: role ARN + session name + external id, SDK auto-refresh), and the adaptor's **ambient runtime identity** (`RUNTIME_IDENTITY`: instance profile / ECS RAM role / env). Modeled on the BYOC design of `~/ws/engula_serverless_controller` (§7.1). |
| Host-pool integration scope | **Adaptor + Java client**: phase 1–9 = standalone adaptor; phase 10 = client + host-pool registration inside `cachecloud-web`. No UI work. |
| API authentication | **HMAC-SHA256 signature** per client (AccessKey/SecretKey, timestamp window, nonce replay cache) |
| Packaging & storage | **Executable Spring Boot jar**, own port, **own MySQL schema** `cloud_provider_adaptor` |
| Language / framework | Same as `cachecloud-web`: Java 8, Spring Boot 2.2.9, Maven, MyBatis |
| Doc language | This plan is in English (matching the request); **code comments and user-facing messages stay Chinese** per `AGENTS.md` |

## 1. Scope

**In scope (v1)**
- Cloud credential CRUD, masking, encryption at rest, verification against the real cloud. **Four auth types** per credential (§7.1): `AK_SK`, `STS_TOKEN` (temporary access key + session token, with expiration), `ASSUME_ROLE` (STS role assumption with external id, SDK-managed refresh), `RUNTIME_IDENTITY` (no stored secret).
- Region / zone / instance-type / image queries (pass-through with short TTL cache).
- VPC and subnet: list, create, delete, adopt (sync) existing ones; a default "cachecloud" security group created idempotently.
- VM lifecycle: create (1–10 at once), list, get, sync, start, stop, reboot, delete; normalized status; asynchronous operations with polling; SSH readiness probe.
- VM bootstrap so CacheCloud can SSH in: cloud-init user-data creating the CacheCloud SSH user (password or public key), security-group rules, base kernel settings.
- Host-pool write-back (`REGISTERED` / `REMOVED`) and delete guard.
- `cachecloud-web`: HMAC client, `CloudVmService` (provision → register → release), minimal JSON endpoints behind the existing admin login.
- `MockCloudProvider` (in-memory, nothing real) for unit tests and API-shape checks without Docker.
- **Local dev mode — Docker containers as VM instances** (`DockerCloudProvider`, design §3.12): static IPs on a dedicated bridge network, SSH on 22 with the CacheCloud bootstrap user, CacheCloud dirs and tools; the whole chain (provision → SSH probe → `cachecloud-web` registration → Redis install via `wget` from a local repository container → release) runs locally with zero cloud credentials. Pattern from `~/ws/cloud-redis-manager` (`docs/design/07-host-pool-provisioning.md` §3, `01-foundation.md` §7).
- **Optional long polling** on the operations endpoints (`waitSeconds` ≤ 30, `DeferredResult` + in-process wake-up by the poller) on top of the async-job model — the same long-poll-with-hook pattern as `~/ws/cloud-redis-manager` (`docs/design/04-job-engine.md`, claim long-poll ≤ 5 s).

**Out of scope (v1)**
- Prepaid / reserved billing, spot instances, disk resize, snapshots, custom images, elastic IPs as standalone resources, full security-group management, k8s pods.
- Webhooks/callbacks from the adaptor to `cachecloud-web` (polling instead).
- UI pages in `cachecloud-web`.
- High availability / horizontal scaling of the adaptor (single instance, in-JVM poller).
- KMS / Vault for the credential master key (interface kept pluggable).
- Tests against real clouds in CI (manual verification checklist instead).

## 2. Context — what exists today (verified in the repo)

- Host pool = `machine_info` + `machine_room` tables (`cachecloud-web/sql/3.3.sql:1186`, `:1239`). Hosts are added by hand: `MachineManageController.doAdd` (`cachecloud-web/src/main/java/com/sohu/cache/web/controller/MachineManageController.java:181`) builds a `MachineInfo` and calls `MachineDeployCenter.addMachine` → `machineDao.saveMachineInfo`, which is an **upsert on `ip`** (`cachecloud-web/src/main/resources/mapper/MachineDao.xml:158`).
- `machine_info.room` stores the **`machine_room.name`** string, not an id (`templates/manage/machine/addMachine.html:48`). `machine_room` has no unique key on `name`; `MachineRoomDao.getEffectiveRoom()` lists valid rooms, so "find by name, else create" is done in Java.
- SSH credentials used by CacheCloud are **global**, from `system_config` (`cachecloud.machine.ssh.name/password`, `cachecloud.public.user.name`, `cachecloud.public.key.pem`, `cachecloud.ssh.auth.type` — Java fallback in `ConstUtils` is public key `2`, while `3.3.sql` seeds `1` = password) and are loaded into `ConstUtils` statics by `ConfigServiceImpl` (`cachecloud-web/src/main/java/com/sohu/cache/web/service/impl/ConfigServiceImpl.java:67`). Per-machine `ssh_user/ssh_passwd` columns exist but `PortGenerator` ignores them (`machine/package-readme.md:27`). ⇒ VMs must be bootstrapped with *that* user/key.
- `machine_info.groupId` ("非0表示外部提供的资源", schema comment) is written but never read for machines (only `InstanceInfo.groupId` is used, in `BaseController`). Safe to use as an informational marker.
- `machine_info.ip` is `varchar(16)` — IPv4 only.
- Admin endpoints under `/manage/**` are protected by enumerating single-segment paths in `spring/spring-mvc.xml` (`<mvc:mapping path="/manage/<segment>/*"/>`); a new controller needs its own mapping line.
- `cachecloud-web` already depends on Apache `httpclient` 4.5.13 and Spring Web (`RestTemplate`) but defines no `RestTemplate` bean (`InstanceDeployCenterImpl` has an unused `@Autowired(required=false) RestTemplate`).
- `AESCoder` in `cachecloud-web` uses AES/ECB — do **not** reuse it for cloud credentials; the adaptor ships its own AES-GCM cipher.
- Build: root `pom.xml` lists two modules; CI = JDK 1.8 `mvn -B package` (`.github/workflows/maven.yml`); locally use JDK 11 (`JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64`). JDK 17+ breaks only the *war* goal of `cachecloud-web`, so building the new module alone works on any JDK, but build the whole reactor with 11.
- `cachecloud-web` enables Maven resource filtering on `src/main/resources` (`cachecloud-web/pom.xml:310`), which substitutes `${...}` in yml at build time. The new module must **not** enable filtering so Spring placeholders survive.
- Surefire is `skipTests=true` in the root `pluginManagement`; no module has tests. The new module overrides this **for itself only** (§14).

## 3. Architecture

### 3.1 Approaches considered

| | A. Single module, packages per provider *(chosen)* | B. Multi-module (`-api`, `-core`, `-aliyun`, `-aws`, `-server`) | C. Package inside `cachecloud-web` |
|---|---|---|---|
| Pros | One deployable, one pom, same parent; SPI isolates SDKs in `provider.*` packages; trivial to add a provider | SDKs independently versionable; client jar reusable | No new process |
| Cons | Both SDK dependency trees in one jar (controlled with `dependency:tree` checks) | 5 poms for ~40 classes; premature | Couples cloud SDKs into the web war; user explicitly wants a separate API-only sub-project; harder to deploy/evolve independently |

Decision: **A**. If the provider count grows past ~3 or SDK dependency conflicts appear, split the `provider.*` packages into modules (B) without changing the SPI or the HTTP API.

### 3.2 Components

```
 cachecloud-web (phase 10)                     cloud-provider-adaptor (:8081, actuator :8889)
 ┌───────────────────────────────┐   HMAC    ┌───────────────────────────────────────────────────────┐
 │ CloudVmManageController       │  HTTP     │ security/HmacAuthFilter ── HmacSigner, NonceCache        │
 │ CloudVmService                │           │ common/ApiResponse, ErrorCode, GlobalExceptionHandler  │
 │ CloudProviderAdaptorClient    ├──────────►│ crypto/CredentialCipher (AES-256-GCM)                  │
 │ MachineDeployCenter.addMachine│           │ credential/ CredentialController, CredentialService    │
 │ (existing host pool)          │           │ provider/    MetadataController, CloudProvider(SPI),     │
 └───────────────────────────────┘           │              CloudProviderRegistry, ProviderException   │
                                             │   ├── aliyun/ AliyunCloudProvider, AliyunClientFactory…  │
                                             │   ├── aws/    AwsCloudProvider, AwsClientFactory…        │
                                             │   ├── mock/    MockCloudProvider (in-memory fake)      │
                                             │   └── docker/  DockerCloudProvider (local dev:      │
                                             │               containers as VMs, property-gated)   │
                                             │ network/    VpcController, SubnetController, NetworkService │
                                             │ vm/         VmController, VmService, VmBootstrapService, SshProbe │
                                             │ operation/  OperationController, OperationService, OperationPoller │
                                             │ MySQL schema cloud_provider_adaptor (MyBatis mappers)    │
                                             └───────────────────────────────────────────────────────┘
                                                                 │ official SDKs
                                                   ┌─────────────┴─────────────┐
                                                   │ Alibaba Cloud ECS/VPC   AWS EC2/VPC           │
                                                   └───────────────────────────┘
```

### 3.3 Lifecycle of an asynchronous call (create VM)

1. `POST /v1/vms` → `HmacAuthFilter` verifies the signature → `VmController` validates → `VmService.create()`:
   inserts `cloud_operation` (`PENDING`, `action=CREATE_VM`, `target_status=RUNNING`) and one `cloud_vm` row per requested instance (`PENDING`, `instance_id = NULL`, `create_operation_id = op.id`), calls `CloudProvider.runInstances()` with `clientToken = cpa-op-<opId>-<zone>`, back-fills `instance_id`s, sets the operation `RUNNING`, returns **202** with the operation.
2. `OperationPoller` (every 10 s) loads `RUNNING` operations grouped by (credential, region), calls `listInstances(ids)`, updates `cloud_vm.status`, and when `status == target_status` runs the SSH probe (port 22 open) before marking `SUCCESS`. After 30 min → `FAILED(TIMEOUT)`.
3. Caller polls `GET /v1/operations/{id}` until terminal, then `GET /v1/vms/{id}` for IPs and specs.
4. (phase 10) `cachecloud-web` registers the VM into `machine_info` and calls `PUT /v1/vms/{id}/host-pool {status: REGISTERED}`.

## 4. Module & build

**Path:** `cloud-provider-adaptor/` at repo root. **Coordinates:** `com.sohu.tv:cloud-provider-adaptor:1.0-SNAPSHOT`, `packaging jar`, parent `com.sohu.tv:cachecloud-parent:1.0-SNAPSHOT`. Add `<module>cloud-provider-adaptor</module>` to the root `pom.xml`.

**Root package:** `com.sohu.cache.cloud`. Main class: `com.sohu.cache.cloud.CloudProviderAdaptorApplication` (`@SpringBootApplication @MapperScan("com.sohu.cache.cloud.*.dao") @EnableScheduling`).

**pom highlights**
- Parent + Boot/Spring Cloud BOM imports exactly like `cachecloud-custom/pom.xml:15-33` (each module re-imports them today; keep the pattern).
- Dependencies: `spring-boot-starter-web`, `-validation`, `-jdbc`, `-actuator`, `-test` (test), `mybatis-spring-boot-starter` **2.1.4** (explicitly pinned here for Spring Boot 2.2 + Java 8 autoconfig compatibility — root pom's 1.3.1 is Boot 1.5 era and has `SpringBootVFS` fat-jar alias-scanning bugs), `HikariCP` 3.3.1, `mysql-connector-java` (managed), `lombok` 1.18.30 (provided), `guava` (managed), `springfox-swagger2` + `springfox-swagger-ui` (managed), `junit` 4.13.1 (managed). Exclude `log4j-api` from logging like `cachecloud-web/pom.xml:55-61`.
- New version properties — pin at implementation time to the latest versions that still support Java 8 (numbers below are what Maven Central showed while writing; re-check):
  - `<aliyun.sdk.version>` for `com.aliyun:ecs20140526` and `com.aliyun:vpc20160428` (~8.x). Brings okhttp 4 + kotlin-stdlib transitively; run `mvn dependency:tree` and document. Declare `com.aliyun:credentials-java` explicitly (JDK 8+, the credential-provider library behind all four auth types; version aligned with the one `tea-openapi` pulls in).
  - `<aws.sdk.version>` for the imported `software.amazon.awssdk:bom` (~2.59.x); artifacts `ec2`, `sts` (for `StsClient`, `GetCallerIdentity` and `StsAssumeRoleCredentialsProvider`), `url-connection-client`. Do not use AWS SDK v1 (end of support).
- `spring-boot-maven-plugin` (`${spring.boot.version}`) with `mainClass`, `<executable>true</executable>`, goal `repackage` → `cloud-provider-adaptor/target/cloud-provider-adaptor.jar`.
- `maven-surefire-plugin` **2.22.2** with `<skipTests>false</skipTests>` (overrides the parent's `2.16` and `true` for this module only, ensuring clean JUnit 4 runs on both JDK 8 and JDK 11).
- **No** `<resources><filtering>` block. `maven-deploy-plugin` `<skip>true</skip>` like the other modules.

**Commands**
```bash
# module only (JDK 11 locally; CI uses JDK 8)
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor clean package
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test        # unit tests
# whole reactor (CI parity)
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package
```
Java 8 source/target come from the root `pluginManagement`; keep code Java-8-only (no `var`, `List.of`, `String.isBlank`, `java.net.http`). Lombok 1.18.30 is fine on JDK 8–21.

## 5. Runtime & configuration

| Item | Value |
|---|---|
| Ports | app **8081**, actuator **8889** (mirrors `cachecloud-web` 8080/8888 split) |
| Profiles | `application-local.yml` (default), `application-test.yml`, `application-online.yml` |
| DB | schema `cloud_provider_adaptor`, Hikari pool, MyBatis autoconfig (`mybatis.mapper-locations`, `@MapperScan`) — same framework as `cachecloud-web`, autoconfigured instead of XML-wired |
| Schema script | `cloud-provider-adaptor/sql/1.0.sql` |
| API prefix | `/v1/**` (JSON, UTF-8) |
| Docs | springfox at `/swagger-ui.html`, `/v2/api-docs` |
| Health | `/actuator/health` on 8889; expose only `health,info,metrics,prometheus` |

```yaml
# application.yml
spring:
  application.name: cloud-provider-adaptor
  profiles.active: local
  jackson.serialization.WRITE_DATES_AS_TIMESTAMPS: false
  jackson.time-zone: Asia/Shanghai
server:
  port: 8081
  address: 127.0.0.1                  # online: loopback only (co-located cachecloud-web); local overrides to 0.0.0.0
management:
  server.port: 8889
  endpoints.web.exposure.include: health,info,metrics,prometheus
mybatis:
  mapper-locations: classpath:mapper/*.xml
  type-aliases-package: com.sohu.cache.cloud.credential.entity,com.sohu.cache.cloud.network.entity,com.sohu.cache.cloud.vm.entity,com.sohu.cache.cloud.operation.entity
  configuration.map-underscore-to-camel-case: true
cpa:
  security:
    clock-skew-seconds: 300
    allowed-cidrs: []                 # optional extra IP allow-list
    clients:
      - access-key: cachecloud-web
        secret-key: ${CPA_CLIENT_CACHECLOUD_WEB_SECRET}
        name: cachecloud-web
  credential:
    encrypt-key: ${CPA_CREDENTIAL_ENCRYPT_KEY}   # base64 of 32 random bytes; app refuses to start without it
    token-expiry-warn-minutes: 15      # STS_TOKEN: warn + flag "expiresSoon" below this remaining lifetime
    default-role-duration-seconds: 3600  # ASSUME_ROLE default (AWS: 900–43200, bounded by the role's max session duration)
  provider:
    metadata-cache-minutes: 10
    default-timeout-ms: 20000
    aws.default-region: us-east-1
    aws.sts-region: us-east-1          # region of the StsClient used for ASSUME_ROLE / GetCallerIdentity
    aws.image-owner-ids: amazon,099720109477   # Amazon Linux, Ubuntu (adjust for cn partitions)
  operation:
    poll-interval-ms: 10000
    timeout-minutes: 30
    wait-max-seconds: 30               # long-poll upper bound (waitSeconds), design §3.18
    ssh-probe-timeout-minutes: 5
    ssh-probe-enabled: true            # set false when the adaptor has no network route to the VM subnet; CREATE_VM then completes on RUNNING and cachecloud-web's checkSsh step is the readiness gate
  bootstrap:
    ssh-user: cachecloud-open
    ssh-mode: password          # password | keypair
    ssh-password: ${CPA_BOOTSTRAP_SSH_PASSWORD}      # must equal cachecloud.machine.ssh.password in cachecloud-web
    ssh-public-key: ${CPA_BOOTSTRAP_SSH_PUBLIC_KEY}  # public half of cachecloud.public.key.pem (keypair mode)
    ssh-uid: 400                # cachecloud-init.sh creates the user with uid/gid 400
    allow-ssh-cidrs: [127.0.0.1/32]   # cachecloud-web IPs allowed to reach port 22
    allow-redis-cidrs: [127.0.0.1/32] # cachecloud-web + application CIDRs allowed to reach Redis ports (tcp 6379-65535)
    security-group-name: cachecloud-redis-sg
  mock:
    enabled: false
  docker:                              # local dev mode only (design §3.12); refused on non-local profiles
    enabled: false                     # true in application-local.yml
    network: cpa-devnet
    subnet-cidr: 172.28.0.0/24
    ip-start: 172.28.0.11
    zones: devnet-1,devnet-2           # logical multi-AZ zones (subnets subnet-devnet-1, subnet-devnet-2) for local primary/replica affinity tests
    images: cpa-dev-vm:ubuntu-22.04(ubuntu),cpa-dev-vm:debian-12(debian)
    instance-specs: dev-1vcpu-2gb(1,2048,x86_64),dev-2vcpu-4gb(2,4096,x86_64),dev-4vcpu-8gb(4,8192,x86_64),dev-8vcpu-16gb(8,16384,x86_64),dev-2vcpu-4gb-arm(2,4096,arm64)   # name(cpu,memoryMb,arch); first is below the floor, last exercises the arch guard
    disk-gb: 40
    stop-timeout-seconds: 5
    publish-debug-ports: false
    cli-timeout-ms: 30000
  vm:                                 # instance type rules (design §3.7, ported from cloud-redis-manager)
    min-vcpu: 2                       # launch_min_vcpu counterpart; specs below are ineligible (BELOW_FLOOR)
    allow-arm64: false                # CacheCloud installs x86_64 Redis builds
    allowed-families: { aliyun: [], aws: [], docker: [] }   # optional family allowlist (e.g. r7,g7 / r6i,m6i); empty = allow all; others → FAMILY_NOT_ALLOWED
    default-instance-type: { aliyun: ecs.g7.large, aws: m6i.large, docker: dev-2vcpu-4gb }   # YAML fallback when no cloud_launch_setting row exists
    min-disk-gb: 10
    max-disk-gb: 2048
  price-table-file: classpath:price-table.json   # optional; { "currency": "USD", "providers": { "aliyun": { "cn-hangzhou": { "ecs.g7.large": 0.7 } } } } hourly; unknown → null
  network:                            # same-VPC rule (design §3.16): cachecloud-web and the adaptor share one VM in the home VPC
    enforce-mode: strict              # online→strict, test→warn, local→off; strict refuses VPC_MISMATCH before any cloud call
    home: { provider-code: aliyun, region-id: cn-hangzhou, vpc-id: vpc-bp1xxxx, private-ip: 172.16.0.10, subnet-id: vsw-bp1yyyy }
    allowed-vpcs: []                  # explicitly peered VPCs
    metadata-timeout-ms: 1000
```

```yaml
# application-local.yml (docker mode + local DB defaults)
cpa:
  docker.enabled: true
  operation.poll-interval-ms: 2000
  bootstrap.ssh-password: cachecloud-open      # = cachecloud.machine.ssh.password seeded in cachecloud-web's local system_config
  network.enforce-mode: off                    # local "home" is vpc-local / cpa-devnet by construction
server:
  address: 0.0.0.0                             # cachecloud-web may run in a container on cpa-devnet
spring:
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/cloud_provider_adaptor?useUnicode=true&characterEncoding=UTF8&autoReconnect=true&serverTimezone=Asia/Shanghai
    username: cpa
    password: cpa
    driver-class-name: com.mysql.cj.jdbc.Driver
    hikari:
      minimum-idle: 1
      maximum-pool-size: 5
```

Startup checks (`config/StartupValidator`, fail fast, log the property name — never its value): `cpa.credential.encrypt-key` decodes to 32 bytes; at least one `cpa.security.clients` entry; bootstrap password or public key present depending on `ssh-mode`.

## 6. Data model — `cloud-provider-adaptor/sql/1.0.sql`

```sql
CREATE DATABASE IF NOT EXISTS `cloud_provider_adaptor` DEFAULT CHARSET utf8mb4;
-- 建议单独账号: CREATE USER 'cpa'@'%' IDENTIFIED BY 'cpa'; GRANT ALL ON cloud_provider_adaptor.* TO 'cpa'@'%';

CREATE TABLE `cloud_credential` (
  `id`               bigint unsigned NOT NULL AUTO_INCREMENT,
  `name`             varchar(64)  NOT NULL COMMENT '凭证名称(唯一)',
  `provider_code`    varchar(32)  NOT NULL COMMENT '云厂商: aliyun / aws',
  `auth_type`        varchar(32)  NOT NULL DEFAULT 'AK_SK' COMMENT '认证类型: AK_SK / STS_TOKEN / ASSUME_ROLE / RUNTIME_IDENTITY',
  `access_key_id`    varchar(512) DEFAULT NULL COMMENT 'AccessKeyId(密文); RUNTIME_IDENTITY为空',
  `access_key_secret` varchar(1024) DEFAULT NULL COMMENT 'AccessKeySecret(密文)',
  `security_token`   varchar(8192) DEFAULT NULL COMMENT 'STS临时令牌 SecurityToken/SessionToken(密文), 仅STS_TOKEN',
  `token_expiration` datetime DEFAULT NULL COMMENT 'STS_TOKEN过期时间',
  `role_arn`         varchar(512) DEFAULT NULL COMMENT 'ASSUME_ROLE角色ARN (arn:aws:iam::<acct>:role/<name> / acs:ram::<uid>:role/<name>)',
  `role_session_name` varchar(64) DEFAULT NULL COMMENT 'ASSUME_ROLE会话名, 默认 cachecloud-provider-adaptor',
  `external_id`      varchar(256) DEFAULT NULL COMMENT 'ASSUME_ROLE外部ID(防混淆代理), AWS跨账号必填',
  `role_session_duration_seconds` int DEFAULT NULL COMMENT 'ASSUME_ROLE会话时长, 默认取cpa.credential.default-role-duration-seconds',
  `session_policy_json` varchar(2048) DEFAULT NULL COMMENT 'ASSUME_ROLE内联会话策略(JSON明文, 非密钥)',
  `base_source`      varchar(16) NOT NULL DEFAULT 'STORED' COMMENT 'ASSUME_ROLE的基础身份来源: STORED=本记录ak/sk, RUNTIME=适配器自身运行时身份',
  `secret_fingerprint` varchar(64) DEFAULT NULL COMMENT 'HMAC-SHA256(主密钥, provider|authType|discriminator): AK_SK/STS_TOKEN用ak, ASSUME_ROLE用roleArn, RUNTIME_IDENTITY用runtime; 不可逆',
  `account_alias`    varchar(128) DEFAULT NULL COMMENT '云账号别名/主账号ID',
  `identity_arn`     varchar(512) DEFAULT NULL COMMENT '最近一次verify解析到的调用者身份ARN(GetCallerIdentity)',
  `extra_json`       varchar(2048) DEFAULT NULL COMMENT '扩展参数JSON',
  `status`           tinyint NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  `last_verify_time` datetime DEFAULT NULL COMMENT '最近一次校验时间',
  `last_verify_ok`   tinyint DEFAULT NULL COMMENT '最近一次校验结果 1成功 0失败',
  `last_verify_message` varchar(512) DEFAULT NULL COMMENT '最近一次校验消息(已脱敏)',
  `create_time`      datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`      datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_name` (`name`), KEY `idx_fingerprint` (`secret_fingerprint`)
) ENGINE=InnoDB COMMENT='云凭证';

CREATE TABLE `cloud_audit_log` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `client_key`  varchar(64) NOT NULL COMMENT '调用方access-key',
  `action`      varchar(32) NOT NULL COMMENT 'VIEW/CREATE/UPDATE/DELETE/VERIFY/RESET',
  `resource_type` varchar(32) NOT NULL COMMENT 'CREDENTIAL',
  `resource_id` varchar(64) DEFAULT NULL,
  `detail`      varchar(512) DEFAULT NULL COMMENT '脱敏摘要, 如 ***abcd / arn:aws:iam::***1234:role/x',
  `client_ip`   varchar(64) DEFAULT NULL,
  `request_id`  varchar(64) DEFAULT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`), KEY `idx_resource` (`resource_type`,`resource_id`,`create_time`)
) ENGINE=InnoDB COMMENT='凭证访问审计(VM等资源的操作审计由cloud_operation承担)';

CREATE TABLE `cloud_vpc` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id` bigint unsigned NOT NULL,
  `provider_code` varchar(32) NOT NULL,
  `region_id`     varchar(64) NOT NULL,
  `vpc_id`        varchar(64) NOT NULL COMMENT '云上VPC ID',
  `vpc_name`      varchar(128) DEFAULT NULL,
  `cidr_block`    varchar(64) NOT NULL,
  `is_default`    tinyint NOT NULL DEFAULT 0,
  `status`        varchar(32) DEFAULT NULL,
  `managed`       tinyint NOT NULL DEFAULT 1 COMMENT '1=本服务创建(可删除) 0=仅纳管(只读)',
  `extra_json`    varchar(2048) DEFAULT NULL,
  `create_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_vpc` (`provider_code`,`region_id`,`vpc_id`)
) ENGINE=InnoDB COMMENT='VPC';

CREATE TABLE `cloud_subnet` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id` bigint unsigned NOT NULL,
  `provider_code` varchar(32) NOT NULL,
  `region_id`     varchar(64) NOT NULL,
  `zone_id`       varchar(64) NOT NULL,
  `vpc_id`        varchar(64) NOT NULL,
  `subnet_id`     varchar(64) NOT NULL COMMENT '云上子网ID(vSwitch / Subnet)',
  `subnet_name`   varchar(128) DEFAULT NULL,
  `cidr_block`    varchar(64) NOT NULL,
  `available_ip_count` int DEFAULT NULL,
  `status`        varchar(32) DEFAULT NULL,
  `managed`       tinyint NOT NULL DEFAULT 1,
  `extra_json`    varchar(2048) DEFAULT NULL,
  `create_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_subnet` (`provider_code`,`region_id`,`subnet_id`), KEY `idx_vpc` (`vpc_id`)
) ENGINE=InnoDB COMMENT='子网';

CREATE TABLE `cloud_vm` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id` bigint unsigned NOT NULL,
  `provider_code` varchar(32) NOT NULL,
  `region_id`     varchar(64) NOT NULL,
  `zone_id`       varchar(64) NOT NULL,
  `instance_id`   varchar(64) DEFAULT NULL COMMENT '云上实例ID(i-bp1… / i-0…), 创建前为NULL以支持批量PENDING行, 创建后回填',
  `create_operation_id` bigint unsigned DEFAULT NULL COMMENT '创建该虚机的操作ID(支持批量CREATE_VM轮询)',
  `instance_name` varchar(128) DEFAULT NULL,
  `instance_type` varchar(64) DEFAULT NULL,
  `image_id`      varchar(128) DEFAULT NULL,
  `vpc_id`        varchar(64) DEFAULT NULL,
  `subnet_id`     varchar(64) DEFAULT NULL,
  `private_ip`    varchar(64) DEFAULT NULL,
  `public_ip`     varchar(64) DEFAULT NULL,
  `status`        varchar(32) NOT NULL COMMENT '归一化状态: PENDING/STARTING/RUNNING/REBOOTING/STOPPING/STOPPED/TERMINATING/TERMINATED/UNKNOWN',
  `target_status` varchar(32) DEFAULT NULL COMMENT '进行中操作的目标状态',
  `charge_type`   varchar(32) DEFAULT NULL COMMENT 'PostPaid(默认)',
  `cpu`           int DEFAULT NULL COMMENT 'vCPU',
  `memory_gb`     int DEFAULT NULL,
  `disk_gb`       int DEFAULT NULL COMMENT '系统盘+数据盘',
  `os_type`       varchar(32) DEFAULT NULL COMMENT 'centos / ubuntu / amazon-linux …',
  `placement_role` varchar(16) NOT NULL DEFAULT 'ANY' COMMENT '部署角色亲和标签: PRIMARY / REPLICA / SENTINEL / ANY',
  `host_pool_status` varchar(32) NOT NULL DEFAULT 'NOT_REGISTERED' COMMENT 'NOT_REGISTERED/REGISTERED/REMOVED(cachecloud-web回写)',
  `managed`       tinyint NOT NULL DEFAULT 1,
  `extra_json`    varchar(4096) DEFAULT NULL,
  `create_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_instance` (`provider_code`,`region_id`,`instance_id`),
  KEY `idx_private_ip` (`private_ip`), KEY `idx_status` (`status`), KEY `idx_create_op` (`create_operation_id`),
  KEY `idx_zone_role` (`zone_id`,`placement_role`)
) ENGINE=InnoDB COMMENT='云主机';

CREATE TABLE `cloud_launch_setting` (
  `id`             bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id`  bigint unsigned NOT NULL,
  `provider_code`  varchar(32) NOT NULL,
  `region_id`      varchar(64) NOT NULL,
  `role_scope`     varchar(16) NOT NULL DEFAULT 'DEFAULT' COMMENT '作用角色: DEFAULT / DATA(主从数据节点) / SENTINEL(哨兵)',
  `instance_type`  varchar(64) DEFAULT NULL COMMENT '默认实例规格(保存时按云上目录+VmRules校验)',
  `image_id`       varchar(128) DEFAULT NULL COMMENT '默认镜像ID或名称',
  `zone_id`        varchar(64) DEFAULT NULL COMMENT '默认可用区',
  `subnet_id`      varchar(64) DEFAULT NULL COMMENT '默认子网ID',
  `zone_plan_json` varchar(2048) DEFAULT NULL COMMENT '可选默认主从可用区方案JSON(ZonePlan)',
  `system_disk_gb` int DEFAULT NULL,
  `data_disk_gb`   int DEFAULT NULL,
  `updated_by`     varchar(64) DEFAULT NULL COMMENT '最后修改的调用方access-key',
  `create_time`    datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`    datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_launch_setting` (`credential_id`,`region_id`,`role_scope`)
) ENGINE=InnoDB COMMENT='运行期可配置的默认启动/机型参数(按凭证+区域+角色)';

CREATE TABLE `cloud_operation` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `credential_id` bigint unsigned NOT NULL,
  `provider_code` varchar(32) NOT NULL,
  `region_id`     varchar(64) NOT NULL,
  `resource_type` varchar(32) NOT NULL COMMENT 'VM/VPC/SUBNET',
  `resource_id`   varchar(64) DEFAULT NULL COMMENT '云上资源ID(单资源操作回填; 批量CREATE_VM为NULL, 由cloud_vm.create_operation_id关联)',
  `action`        varchar(32) NOT NULL COMMENT 'CREATE_VM/START_VM/STOP_VM/REBOOT_VM/DELETE_VM/CREATE_VPC/DELETE_VPC/CREATE_SUBNET/DELETE_SUBNET',
  `status`        varchar(16) NOT NULL COMMENT 'PENDING/RUNNING/SUCCESS/FAILED',
  `target_status` varchar(32) DEFAULT NULL COMMENT '资源需达到的归一化状态',
  `provider_request_id` varchar(128) DEFAULT NULL,
  `provider_task_id`    varchar(128) DEFAULT NULL,
  `request_json`  varchar(4096) DEFAULT NULL COMMENT '发起请求的参数(不含密钥)',
  `result_json`   varchar(4096) DEFAULT NULL,
  `error_code`    varchar(64) DEFAULT NULL,
  `error_message` varchar(1024) DEFAULT NULL,
  `created_by`    varchar(64) DEFAULT NULL COMMENT '调用方access-key',
  `create_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`   datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `finish_time`   datetime DEFAULT NULL,
  PRIMARY KEY (`id`), KEY `idx_status` (`status`), KEY `idx_resource` (`resource_type`,`resource_id`)
) ENGINE=InnoDB COMMENT='异步操作记录';
```

Notes: `cloud_vm.target_status` mirrors the running operation's target so the VM list can show "→ RUNNING" without a join; the poller clears it on completion. `request_json` must never contain secrets or user-data bodies.

## 7. Provider abstraction (`com.sohu.cache.cloud.provider`)

```java
/** 云厂商统一SPI: 每个厂商一个实现, 由CloudProviderRegistry按code分发 */
public interface CloudProvider {
    String code();                                                    // "aliyun" / "aws"

    // ---- 元数据(只读) ----
    CallerIdentity verifyCredential(CloudCredential c);   // 云上 GetCallerIdentity; 失败抛 ProviderException
    List<Region> listRegions(CloudCredential c);
    List<Zone> listZones(CloudCredential c, String regionId);
    List<InstanceSpec> listInstanceSpecs(CloudCredential c, String regionId, String zoneId);
    List<Image> listImages(CloudCredential c, String regionId, String osType);

    // ---- 网络 ----
    List<Vpc> listVpcs(CloudCredential c, String regionId, Collection<String> vpcIds);
    String createVpc(CloudCredential c, String regionId, String name, String cidr, String description);
    void deleteVpc(CloudCredential c, String regionId, String vpcId);
    List<Subnet> listSubnets(CloudCredential c, String regionId, String vpcId, String zoneId);
    String createSubnet(CloudCredential c, String regionId, String zoneId, String vpcId, String name, String cidr);
    void deleteSubnet(CloudCredential c, String regionId, String subnetId);
    String ensureSecurityGroup(CloudCredential c, String regionId, String vpcId, SecurityGroupSpec spec); // 幂等
    SshKeyPairRef ensureSshKeyPair(CloudCredential c, String regionId, String keyPairName, String publicKeyBody); // 幂等导入公钥

    // ---- 虚机 ----
    List<VmInstance> listInstances(CloudCredential c, String regionId, VmFilter filter); // ids / privateIps / vpcId / subnetId
    VmInstance getInstance(CloudCredential c, String regionId, String instanceId);       // 已释放返回null
    List<String> runInstances(CloudCredential c, RunVmRequest req, String clientToken);  // 同步部分, 返回实例ID
    void startInstance(CloudCredential c, String regionId, String instanceId);
    void stopInstance(CloudCredential c, String regionId, String instanceId, boolean force);
    void rebootInstance(CloudCredential c, String regionId, String instanceId, boolean force);
    void deleteInstance(CloudCredential c, String regionId, String instanceId);
}
```

- `CloudCredential` is a **decrypted in-memory DTO** (`id, providerCode, authType, accessKeyId, accessKeySecret, securityToken, tokenExpiration, roleArn, roleSessionName, externalId, roleSessionDurationSeconds, sessionPolicyJson, baseSource, extra Map`), never an entity, never logged (`toString` masks every secret).
- `CloudProviderRegistry` collects all `CloudProvider` beans into `Map<code, provider>`; unknown code → `400 INVALID_PARAM` ("不支持的云厂商").
- `ProviderException extends RuntimeException` carries `providerCode`, provider error code/message → mapped to `422 PROVIDER_ERROR` (§8.1).
- Each real provider has a **client factory** (`AliyunClientFactory`, `AwsClientFactory`) that (a) maps `authType` to an SDK credential provider (§7.1) and (b) caches SDK clients per credential (and per region for AWS, whose clients are region-scoped), keyed by `credentialId + SHA-256(authType|ak|sk|token|roleArn|externalId|…)`, so any rotation evicts the cache automatically. A shared `CredentialClientRegistry` (pattern of `AwsCaller.getCallerByCredentialId` in the reference project) owns the cache, exposes `evict(credentialId)` and closes SDK providers (`StsCredentialsProvider.close()`) on evict and on context shutdown. Aliyun `teaopenapi.models.Config` uses `setCredential(credentials-java Client)` + `regionId` with the SDK's endpoint-rule resolution (`endpoint` unset) — verify against SDK docs.

- **Mock provider** `provider/mock/MockCloudProvider`, `@ConditionalOnProperty("cpa.mock.enabled")`: in-memory instances that move `PENDING → RUNNING` on the first poll, `STOPPING → STOPPED` / `TERMINATING → TERMINATED` on later polls; private IPs are synthetic `192.0.2.x`; `SshProbe` returns `true` immediately when the mock is active; accepts all four `authType`s and reports a synthetic caller identity (`arn:aws:sts::000000000000:assumed-role/mock/mock`).
- **Docker provider (local dev mode)** `provider/docker/DockerCloudProvider`, `@ConditionalOnProperty("cpa.docker.enabled")` and refused on non-local profiles: containers as VM instances behind the same SPI (design §3.12). `docker run/stop/start/restart/rm/inspect/ps` through a `DockerEngine` interface (`DockerCliEngine` = CLI via `ProcessBuilder`, `FakeDockerEngine` in tests); bridge network `cpa-devnet` (`172.28.0.0/24`) is VPC + subnet (`vpc-local` / `subnet-devnet`, zone `devnet-1`, region `local`); static IPs from `172.28.0.11`; labels `cpa.managed=true`, `cpa.vmId`, `cpa.operation`; canned specs `dev-1vcpu-2gb…dev-8vcpu-16gb` → `--cpus/--memory`; image `cpa-dev-vm:ubuntu-22.04` built from `cloud-provider-adaptor/docker/dev-vm/` whose entrypoint is the cloud-init equivalent (creates the CacheCloud SSH user from env, dirs, sshd); auto-seeded credential `local-docker` (`RUNTIME_IDENTITY`); `POST /v1/local/reset` + `GET /v1/local/status` for dev hygiene. Mirrors `~/ws/cloud-redis-manager` `docs/design/07-host-pool-provisioning.md` §3.

### 7.1 Credential auth types (STS support)

AWS STS is the *service* that issues **temporary security credentials** = access key ID + secret access key + **session token** + expiration; "the token" is that session token. Three of the four auth types below are STS-backed; the table shows what is stored and how each SDK consumes it.

| `authType` | Stored (encrypted unless noted) | AWS SDK v2 credential provider | Alibaba Cloud (`credentials-java` `Config.type`) | Refresh |
|---|---|---|---|---|
| `AK_SK` | `accessKeyId`, `accessKeySecret` | `StaticCredentialsProvider.create(AwsBasicCredentials.create(ak, sk))` | `access_key` + `setAccessKeyId/Secret` | n/a (long-term key) |
| `STS_TOKEN` — temporary credentials handed to the adaptor by an external broker (e.g. customer's STS, a CI system) | `accessKeyId`, `accessKeySecret`, `securityToken`, `tokenExpiration` | `StaticCredentialsProvider.create(AwsSessionCredentials.create(ak, sk, token))` | `sts` + `setSecurityToken` | **none** — the SDK treats them as static; the adaptor enforces the expiration (§9) |
| `ASSUME_ROLE` — role assumed through STS (cross-account BYOC or same-account) | base ak/sk (when `baseSource=STORED`), `roleArn`, `roleSessionName`, `externalId`, `roleSessionDurationSeconds`, optional `sessionPolicyJson` (plain) | `StsAssumeRoleCredentialsProvider.builder().stsClient(stsClient(baseProvider)).refreshRequest(AssumeRoleRequest.builder().roleArn().roleSessionName().externalId().durationSeconds().policy().build()).asyncCredentialUpdateEnabled(true).build()` where `baseProvider` = static ak/sk or `DefaultCredentialsProvider.create()` for `baseSource=RUNTIME` | `ram_role_arn` + `setAccessKeyId/Secret` + `setRoleArn("acs:ram::<uid>:role/<name>")` + `setRoleSessionName` + `setExternalId` + `setPolicy` + `setRoleSessionExpiration` (`baseSource=RUNTIME` **not supported** on Alibaba Cloud in v1 — see §16) | **automatic** — the SDK re-assumes before expiry; `resolveCredentials()` blocks if the refresh fails |
| `RUNTIME_IDENTITY` — no secret stored; the adaptor uses its own ambient identity (EC2 instance profile, ECS RAM role, env vars, shared credentials file, IRSA/OIDC) | nothing | `DefaultCredentialsProvider.create()` | `new Client()` default chain (system props → `ALIBABA_CLOUD_*` env → `~/.alibabacloud/credentials` → ECS RAM role → OIDC role) | automatic (instance metadata / SDK) |

Rules enforced by `CredentialService` on create/update (400 `INVALID_PARAM` otherwise):
- `AK_SK` → `accessKeyId` + `accessKeySecret` required. `STS_TOKEN` → those plus `securityToken` and `tokenExpiration` (ISO-8601, in the future). `ASSUME_ROLE` → `roleArn` (format checked per provider: `^arn:aws(-[a-z0-9]+)?:iam::\d{12}:role/.+` / `^acs:ram::\d+:role/.+`), `accessKeyId/Secret` **required when `baseSource=STORED`**, forbidden when `RUNTIME`; `externalId` defaults to a random 16-char value generated by the adaptor and returned once; `roleSessionName` defaults to `cachecloud-provider-adaptor`; `roleSessionDurationSeconds` defaults from config (AWS: 900–43200 and must not exceed the role's max session duration; Aliyun: 900–43200 for RAM roles — confirm in the real-account smoke test). `RUNTIME_IDENTITY` → no secret fields allowed.
- Every create/update is **verified against the cloud by default** (`verify=true`): the adaptor calls `GetCallerIdentity` (AWS `sts:GetCallerIdentity`; Alibaba Cloud STS `GetCallerIdentity` — fall back to `DescribeRegions` if unavailable) and stores the returned `identity_arn`; a failing call rejects the request with `422 PROVIDER_ERROR` and nothing is persisted (pattern of `CredentialCtrl.add` → `describeRegions()` in the reference project).
- Duplicate detection uses `secret_fingerprint = hex(HMAC-SHA256(masterKey, providerCode|authType|discriminator))`, where `discriminator` is `accessKeyId` for `AK_SK`/`STS_TOKEN`, `roleArn` for `ASSUME_ROLE` (so multiple roles sharing one base AK do not collide), and `"runtime"` for `RUNTIME_IDENTITY`, rejecting duplicates (409) without ever decrypt-comparing.
- `CallerIdentity { accountId, userId, arn }` is returned by `verify` so an operator can see *which principal* a credential resolves to (for `ASSUME_ROLE` this is the assumed-role ARN `arn:aws:sts::<acct>:assumed-role/<role>/<session>`).

**Borrowed from the reference project** (`~/ws/engula_serverless_controller`): per-credential caller cache + explicit evict endpoint (`src/aws/AwsCaller.groovy:36-63`, `src/ctrl/byoc/CredentialCtrl.groovy:22-35`); verify-on-create (`CredentialCtrl.groovy:148-156`); masking (`***` + last 4 of AK, ARN account id masked, `CredentialCtrl.groovy:98-110`); `ExternalId` for cross-account roles (`AwsCaller.groovy:166-174`); a trust-policy template endpoint (`CredentialCtrl.groovy:306-323`); audit events on credential view/create. **Not** borrowed: the reversible char-shift "encode" for secrets (`src/model/json/ByocCredential.groovy:18-36`) → AES-256-GCM instead; writing `~/.aws/credentials` or shelling out to the `aws` CLI → SDK calls only.

**Normalized models** (`@Data`, in `provider.model`): `Region(regionId, regionName)`, `Zone(zoneId, zoneName, regionId)`, `InstanceSpec(instanceType, cpu, memoryMb, memoryGb=ceil(mb/1024), arch, family, category, availableInZone, eligible, ineligibleReason, hourlyPrice, monthlyEstimate)`, `Image(imageId, imageName, osType, osVersion, arch)`, `Vpc(vpcId, name, cidrBlock, isDefault, status)`, `Subnet(subnetId, vpcId, zoneId, name, cidrBlock, availableIpCount)`, `VmInstance(instanceId, name, type, imageId, vpcId, subnetId, zoneId, privateIp, publicIp, status: VmStatus, cpu, memoryGb, osType, chargeType)`, `RunVmRequest` (`zoneIds`, `instanceType` nullable), `VmFilter`, `SecurityGroupSpec(name, sshCidrs, redisCidrs, intraCidr)`, `VmStatus` enum with `isTerminal()` / `isInProgress()`.

**Instance type & zone placement rules — ported from `~/ws/cloud-redis-manager`** (design §3.7; reference code `center/lib/hosts/adapters/types.ts`, `launchdefaults.ts`, `redis/{placement,nodes,service,cluster}.ts`, `cost.ts`, `launch.ts`): per-zone catalog with availability and arch (`InstanceCatalogService`); vCPU floor `cpa.vm.min-vcpu` (default 2, the reference's `launch_min_vcpu`) marking specs `BELOW_FLOOR`; CacheCloud-specific `cpa.vm.allow-arm64=false` because the Redis builds CacheCloud installs are x86_64 (`ARCH_NOT_ALLOWED`); resolution chain `requested → caller default → cpa.vm.default-instance-type.<provider> → first eligible` (`InstanceSpecSelector`, pure); `LaunchRequestValidator` reporting **every** problem in one 400 (image by id or name, image/spec arch match, zone validity, per-zone subnet match `subnet.zoneId == slot.zoneId`, `zonePlan` anti-affinity, disk bounds); **per-role zone/subnet placement (`ZonePlanner` + `ZonePlan`: `primaryZoneId`/`primarySubnetId`, `replicaZoneIds[]`/`replicaSubnetIds[]`, `replicasPerPrimary`, `affinityMode`, tagging VMs with `cpa:zone`, `cpa:role`, persisting `cloud_vm.placement_role`, plus `zoneSubnets[]` round-robin fallback)**; static price table `cpa.price-table-file` with "unknown → null, never a wrong number" (`PriceTable`, `POST /v1/vms/estimate`, `POST /v1/prices/reload`). Caller-side defaults (`project_launch_setting` counterpart) live in `cachecloud-web` (`cachecloud.cloud.adaptor.defaults`). Not ported: volume types, per-project SSH keypair import (we import one global CacheCloud key instead, §10).

**Status mapping**

| Normalized `VmStatus` | Aliyun ECS `Status` | AWS EC2 `State.Name` |
|---|---|---|
| `PENDING` | `Pending` | `pending` (action = CREATE or unknown) |
| `STARTING` | `Starting` | `pending` (action = START) |
| `RUNNING` | `Running` | `running` |
| `STOPPING` | `Stopping` | `stopping` |
| `TERMINATING` | `Stopping` (action = DELETE) | `shutting-down` |
| `STOPPED` | `Stopped` | `stopped` |
| `TERMINATED` | instance not found | `terminated` or not found |
| `UNKNOWN` | anything else | anything else |

AWS `pending` / `shutting-down` are ambiguous between start/create and terminate; the mapper therefore takes the operation action (`AwsModelMapper.toVmStatus(stateName, action)`), and for instances listed without an operation context maps `pending → PENDING`, `shutting-down → TERMINATING`. Whether Aliyun reports a distinct `Starting` status must be confirmed against the live API in phase 6.

## 8. HTTP API

### 8.1 Conventions
- Envelope for every response: `ApiResponse<T> = { success: boolean, code: String, message: String|null, data: T, requestId: String }`.
- Errors use HTTP status + machine-readable `code`:

| HTTP | code | When |
|---|---|---|
| 400 | `INVALID_PARAM` | bean-validation failure, bad enum |
| 401 | `UNAUTHORIZED` | missing/expired/invalid signature, reused nonce |
| 403 | `FORBIDDEN` | client IP not in `allowed-cidrs` (when configured) |
| 404 | `NOT_FOUND` | unknown id |
| 409 | `CONFLICT` | operation already running on resource; credential still referenced; duplicate credential (same `secret_fingerprint`); VM `REGISTERED` in host pool (unless `force`); resource `managed=0` |
| 409 | `CREDENTIAL_EXPIRED` | `STS_TOKEN` credential's `tokenExpiration` is in the past |
| 409 | `CREDENTIAL_EXPIRING` | `STS_TOKEN` credential expires before the operation timeout (30 min) — the operation could not complete |
| 409 | `VPC_MISMATCH` | production (`enforce-mode=strict`): target `vpcId` is neither the home VPC nor an allowed (peered) one, or `regionId` ≠ home region; refused **before any cloud call** (design §3.16) |
| 422 | `PROVIDER_ERROR` | cloud API rejected the call, including a failed verify on credential create/update (`data = {providerCode, providerErrorCode, providerMessage, requestId}`) |
| 500 | `INTERNAL_ERROR` | anything else |
| 202 | `OK` | asynchronous operation accepted; `data` = Operation |

- Paging: `page` (1-based), `size` (≤ 200) → `data = { total, page, size, items: [] }`.
- Timestamps are ISO-8601 strings (Jackson config in §5).
- Actuator (`/actuator/**`), `/v2/api-docs`, `/swagger-ui.html`, `/webjars/**`, `/error` bypass HMAC. The actuator port 8889 must be unreachable from outside the ops network (firewall; not enforced in code).
- `X-Request-Id` response header + MDC; bodies of `/v1/credentials/**` requests are never logged.

### 8.2 HMAC authentication
- Headers: `X-CPA-Access-Key`, `X-CPA-Timestamp` (epoch seconds), `X-CPA-Nonce` (UUID), `X-CPA-Signature` (Base64).
- `stringToSign = METHOD "\n" path "\n" timestamp "\n" nonce "\n" lowerHex(SHA-256(bodyBytes))` (empty body → SHA-256 of empty input). `path` = request URI without the query string.
- `signature = Base64(HMAC-SHA256(secretKey, stringToSign))`.
- Verify order: known access key → `|now − timestamp| ≤ clock-skew-seconds` → nonce unseen (Guava `Cache`, `expireAfterWrite = 2 × window`) → `MessageDigest.isEqual` on the decoded bytes. Identity (`access-key`) is stored in request attribute `cpa.client` → `cloud_operation.created_by`.
- Body caching: implement a small `CachedBodyRequestWrapper` (reads `InputStream` into `byte[]` once; serves `getInputStream()` and `getReader()` from it). Spring's `ContentCachingRequestWrapper` does not work here because it only fills its cache after the controller has consumed the body.
- Client side (phase 10) uses the identical algorithm; `HmacSignerTest` publishes fixed vectors so both sides can be checked against the same values.

### 8.3 Endpoints

| Method & path | Purpose | Sync/Async |
|---|---|---|
| `GET /v1/providers` | supported providers `[{code, name, authTypes:[…]}]` | sync |
| `GET /v1/credentials?page&size&providerCode&authType` | list credentials (masked; includes `authType`, `tokenExpiration`, `expiresSoon`, `identityArn` masked) | sync |
| `GET /v1/credentials/{id}` | get one (masked) | sync |
| `POST /v1/credentials?verify=true` | create — body per `authType` (below) → `{id, externalId?}`; verified against the cloud first | sync |
| `PUT /v1/credentials/{id}?verify=true` | update; `null` secret fields = unchanged; `authType` may change only together with the required fields | sync |
| `DELETE /v1/credentials/{id}` | delete; 409 if VMs/VPCs/subnets still reference it | sync |
| `POST /v1/credentials/{id}/verify` | `GetCallerIdentity` on the cloud; records `last_verify_*`, `identity_arn` → `{ok, identity:{accountId,userId,arn}}` | sync |
| `POST /v1/credentials/{id}/reset` | evict cached SDK clients / assumed-role sessions (after a trust-policy or key rotation) | sync |
| `GET /v1/credentials/{id}/assume-role-template` | `ASSUME_ROLE` only: cloud-side documents to hand to the account owner — AWS: IAM trust policy with `sts:ExternalId` condition + least-privilege EC2/VPC policy + CLI commands; Alibaba Cloud: RAM trust policy (trusting the adaptor's account UID) + authorization policy | sync |
| `GET /v1/credentials/{id}/regions` | regions | sync (TTL cache) |
| `GET /v1/credentials/{id}/regions/{regionId}/zones` | zones | sync (TTL cache) |
| `GET /v1/credentials/{id}/regions/{regionId}/specs?zoneId=` | instance types **available in the zone** with `arch`, `eligible`, `ineligibleReason` (`BELOW_FLOOR`/`ARCH_NOT_ALLOWED`/`FAMILY_NOT_ALLOWED`), price fields; sorted by cpu/memory/name | sync (TTL cache) |
| `GET /v1/launch-settings?credentialId&regionId&roleScope` · `PUT /v1/launch-settings` | read / save runtime launch & instance-type defaults per `(credentialId, regionId, roleScope=DEFAULT\|DATA\|SENTINEL)`; `PUT` validates every field against the live catalog + `VmRules` and audits | sync |
| `POST /v1/vms/estimate` (`CreateVmRequest` body, incl. `vpcId`, `subnetId`, `imageId`, `zoneIds`, disk sizes) | selected spec + zone assignments + `projectedMonthlyCost` (null when unknown); runs `NetworkGuard` + `LaunchRequestValidator`; no side effects | sync |
| `POST /v1/prices/reload` | re-read `cpa.price-table-file` | sync |
| `GET /v1/credentials/{id}/regions/{regionId}/images?osType=centos\|ubuntu` | Linux images for cachecloud-supported OS | sync (TTL cache) |
| `GET /v1/vpcs?credentialId&regionId&vpcId` | list VPCs (DB rows) | sync |
| `POST /v1/vpcs/sync {credentialId, regionId}` | adopt existing VPCs into DB as `managed=0` | sync |
| `POST /v1/vpcs {credentialId, regionId, name, cidrBlock, description?}` | create VPC | **202** |
| `DELETE /v1/vpcs/{id}` | delete (`managed=1` only) | **202** |
| `GET /v1/subnets?credentialId&regionId&vpcId&zoneId` | list subnets | sync |
| `POST /v1/subnets/sync {credentialId, regionId, vpcId?}` | adopt existing subnets | sync |
| `POST /v1/subnets {credentialId, regionId, zoneId, vpcId, name, cidrBlock}` | create subnet | **202** |
| `DELETE /v1/subnets/{id}` | delete | **202** |
| `GET /v1/vms?credentialId&regionId&zoneId&placementRole&status&ip&hostPoolStatus&page&size` | list VMs (DB rows; filterable by zone & placement role) | sync |
| `GET /v1/vms/by-ip/{ip}` | find by private IP | sync |
| `GET /v1/vms/{id}?refresh=true` | get; `refresh` fetches live status and updates the row | sync |
| `POST /v1/vms/sync {credentialId, regionId}` | import / refresh VMs from the cloud (`managed=0` for unknown ones) | sync |
| `POST /v1/vms` | create 1–10 VMs → Operation | **202** |
| `POST /v1/vms/{id}/start` `/stop {force?}` `/reboot {force?}` | power actions → Operation | **202** |
| `POST /v1/vms/{id}/delete {force?, releaseDisks?}` | release VM → Operation | **202** |
| `PUT /v1/vms/{id}/host-pool {status: REGISTERED\|REMOVED}` | host-pool write-back (phase 10 uses it) | sync |
| `GET /v1/operations/{id}?waitSeconds=0..30` | operation status; **long poll** when `waitSeconds>0` (200 with the current operation on timeout; design §3.18) | sync / long poll |
| `GET /v1/operations?ids=&waitSeconds=&waitFor=any\|all` · `GET /v1/operations?status=RUNNING&resourceType&resourceId&page&size` | wait for several operations (long poll) · list operations | long poll / sync |
| `GET /v1/local/status` · `POST /v1/local/reset` | docker mode only: preconditions (image, network, used IPs, CLI version) · remove all `cpa.managed=true` containers and mark their VMs `TERMINATED` | sync |

`reboot` is marked `SUCCESS` once the cloud API accepts the call (neither cloud exposes an observable intermediate reboot state); it still goes through the operation table for a uniform audit trail.

**Credential request bodies (one per `authType`)**
```json
// AK_SK
{"name":"aliyun-prod","providerCode":"aliyun","authType":"AK_SK",
 "accessKeyId":"LTAI5tabcd","accessKeySecret":"s3cret","accountAlias":"1234567890"}
// STS_TOKEN: temporary credentials obtained elsewhere; tokenExpiration is required
{"name":"aws-temp","providerCode":"aws","authType":"STS_TOKEN",
 "accessKeyId":"ASIAIOSFODNN7EXAMPLE","accessKeySecret":"wJalr…","securityToken":"AQoDYXdzEPT…",
 "tokenExpiration":"2026-12-01T14:34:41+08:00"}
// ASSUME_ROLE, cross-account (BYOC): base identity is the adaptor's own runtime identity
{"name":"customer-a","providerCode":"aws","authType":"ASSUME_ROLE","baseSource":"RUNTIME",
 "roleArn":"arn:aws:iam::112233445566:role/cachecloud-provider","roleSessionName":"cachecloud-provider-adaptor",
 "externalId":"7f3b9c2e1a4d4e6f","roleSessionDurationSeconds":3600,
 "sessionPolicy":"{\"Version\":\"2012-10-17\",\"Statement\":[{\"Effect\":\"Allow\",\"Action\":[\"ec2:*\"],\"Resource\":\"*\"}]}"}
// ASSUME_ROLE, same account, from a stored RAM-user key (Alibaba Cloud)
{"name":"aliyun-role","providerCode":"aliyun","authType":"ASSUME_ROLE","baseSource":"STORED",
 "accessKeyId":"LTAI5tabcd","accessKeySecret":"s3cret",
 "roleArn":"acs:ram::1234567890:role/cachecloud-provider","roleSessionName":"cachecloud-provider-adaptor"}
// RUNTIME_IDENTITY: no secrets at all
{"name":"self","providerCode":"aws","authType":"RUNTIME_IDENTITY"}
```
Response of `GET /v1/credentials` (masked): `{ id, name, providerCode, authType, accessKeyIdMasked:"LTAI****abcd", roleArnMasked:"arn:aws:iam::***4466:role/cachecloud-provider", externalIdMasked:"****4e6f", baseSource, tokenExpiration, expiresSoon:false, identityArn:"arn:aws:sts::112233445566:assumed-role/cachecloud-provider/cachecloud-provider-adaptor", lastVerifyTime, lastVerifyOk, lastVerifyMessage, status }`.

**Create-VM request** (single-zone or multi-zone `zonePlan` for primary/replica affinity)
```json
{
  "credentialId": 1, "regionId": "cn-hangzhou",
  "zonePlan": {
    "primaryZoneId": "cn-hangzhou-i", "primarySubnetId": "vsw-bp1aaa",
    "replicaZoneIds": ["cn-hangzhou-j"], "replicaSubnetIds": ["vsw-bp1bbb"],
    "replicasPerPrimary": 1, "affinityMode": "STRICT_ROLE_ZONE"
  },
  "instanceType": "ecs.g7.large", "imageId": "centos_7_9_x64_20G_alibase_20231220",
  "vpcId": "vpc-bp1xxxx", "securityGroupId": null,
  "count": 2, "namePrefix": "redis-cachecloud-", "chargeType": "PostPaid",
  "systemDiskGb": 40, "dataDiskGb": 200, "assignPublicIp": false,
  "sshMode": "password", "osType": "centos", "tags": {"owner": "cachecloud"}
}
```
Validation: `count` 1–10; `chargeType` must be `PostPaid` (400 otherwise); either `(zoneId, subnetId)`, `zoneSubnets[]`, or `zonePlan` is supplied, and every planned subnet must belong to `vpcId` **and** match its slot's `zoneId` (checked against `cloud_subnet`, live when absent); `securityGroupId == null` ⇒ `VmBootstrapService` ensures the default cachecloud security group on that VPC. Response `202`:
```json
{ "success": true, "code": "OK", "message": null, "requestId": "…",
  "data": { "id": 42, "action": "CREATE_VM", "status": "RUNNING", "resourceType": "VM",
            "vmIds": [101, 102], "targetStatus": "RUNNING", "createTime": "2026-12-01T10:00:00+08:00" } }
```

**Operation object**: `{ id, credentialId, providerCode, regionId, resourceType, resourceId, action, status, targetStatus, vmIds?, providerRequestId, providerTaskId, errorCode, errorMessage, createdBy, createTime, updateTime, finishTime }`.

**VM object**: `{ id, credentialId, providerCode, regionId, zoneId, instanceId, instanceName, instanceType, imageId, vpcId, subnetId, privateIp, publicIp, status, targetStatus, chargeType, cpu, memoryGb, diskGb, osType, placementRole, hostPoolStatus, managed, createTime, updateTime }`.

## 9. Credential security
- `crypto/CredentialCipher`: AES-256-GCM, fresh random 12-byte IV per encryption, 128-bit tag; stored as `v1:` + Base64(iv ‖ ciphertext‖tag). Key = Base64-decoded `cpa.credential.encrypt-key` (32 bytes). Interface `CredentialCipher { String encrypt(String plain); String decrypt(String stored); }` so a KMS/Vault-backed implementation can replace it later.
- Secrets are decrypted only inside `CredentialService.loadDto(id)` right before an SDK call; never appear in responses (`accessKeyId` is returned as `LTAI****abcd`, `externalId` as `****4e6f`, ARN account ids as `***1234`; secrets and tokens never), never in logs, never in `request_json`.
- **`STS_TOKEN` expiration guard** (the SDK does not refresh static session credentials): `loadDto` rejects an expired token with `409 CREDENTIAL_EXPIRED`; `VmService.create` and power actions additionally reject `409 CREDENTIAL_EXPIRING` when `tokenExpiration < now + cpa.operation.timeout-minutes`, because the poller must still be able to reach the cloud when the operation completes; the credential list flags `expiresSoon` (remaining < `token-expiry-warn-minutes`) and a warning is logged once per credential per hour. `OperationPoller` marks in-flight operations of an expired credential `FAILED(CREDENTIAL_EXPIRED)` instead of hammering the cloud. The caller is expected to `PUT` a fresh trio (a future `cachecloud-web` feature may fetch tokens from an external broker — out of scope).
- **`ASSUME_ROLE` hygiene**: `externalId` is required for AWS cross-account roles (confused-deputy protection) and generated by the adaptor when omitted; the trust-policy template endpoint shows the account owner exactly what to create. Cached `StsAssumeRoleCredentialsProvider` instances are closed on evict/reset/shutdown; the role session duration is capped by the role's own max session duration (AWS rejects longer values — surfaced as `422`).
- **Audit**: every credential `VIEW` (list/get), `CREATE`, `UPDATE`, `DELETE`, `VERIFY`, `RESET` writes a `cloud_audit_log` row (`client_key`, `action`, masked `detail`, `client_ip`, `request_id`), mirroring the `Event` records of the reference project. VM/VPC/subnet mutations are already recorded in `cloud_operation.created_by`.
- Master key and bootstrap SSH password come from environment variables (`CPA_CREDENTIAL_ENCRYPT_KEY`, `CPA_BOOTSTRAP_SSH_PASSWORD`); yml files hold only `${…}` placeholders, which survive the build because this module has no resource filtering.
- Recommended: a dedicated MySQL account limited to `cloud_provider_adaptor` (documented in the SQL script). The schema may live on the same MySQL instance as `cachecloud_open`.
- Delete protection: a credential with any `cloud_vm` (not `TERMINATED`), `cloud_vpc` or `cloud_subnet` row → 409.

## 10. VM bootstrap for CacheCloud SSH access

CacheCloud reaches hosts with **one global SSH identity** (§2). Every VM created through the adaptor therefore gets, at first boot:

1. **cloud-init user-data** (`#cloud-config`, Base64-encoded, identical on both clouds; rendered by `VmBootstrapService` with plain `String.replace`, no template engine):

```yaml
#cloud-config
# password mode only: ssh_pwauth: true
ssh_pwauth: true
groups:
  - {{SSH_USER}}
users:
  - name: {{SSH_USER}}
    uid: "{{SSH_UID}}"
    primary_group: {{SSH_USER}}
    shell: /bin/bash
    sudo: ALL=(ALL) NOPASSWD:ALL
    lock_passwd: false            # password mode only; keypair mode sets true (or omits)
    ssh_authorized_keys:          # keypair mode only; password mode omits this key
      - {{SSH_PUBLIC_KEY}}
chpasswd:                         # password mode only (list format works on CentOS 7.9 cloud-init 19.x and Ubuntu 22.04+)
  expire: false
  list: |
    {{SSH_USER}}:{{SSH_PASSWORD}}
runcmd:
  # password mode only (next two lines omitted in keypair mode):
  - mkdir -p /etc/ssh/sshd_config.d && echo 'PasswordAuthentication yes' > /etc/ssh/sshd_config.d/99-cachecloud.conf && sed -i 's/^#\?PasswordAuthentication.*/PasswordAuthentication yes/' /etc/ssh/sshd_config
  - systemctl restart ssh 2>/dev/null || systemctl restart sshd 2>/dev/null || service ssh restart 2>/dev/null || service sshd restart
  - groupmod -g {{SSH_UID}} {{SSH_USER}} 2>/dev/null || true
  - sysctl -w vm.overcommit_memory=1 && echo 'vm.overcommit_memory = 1' >> /etc/sysctl.conf
  - echo never > /sys/kernel/mm/transparent_hugepage/enabled
  - mkdir -p /opt/cachecloud/conf /opt/cachecloud/data /opt/cachecloud/logs /tmp/cachecloud /data/redis && chown -R {{SSH_USER}}:{{SSH_USER}} /opt/cachecloud /tmp/cachecloud /data/redis
```
   The exact cloud-init `users:`/`groups:` schema is verified in phase 6 against a real image. Full host initialization (`redis-ecs/script/cachecloud-init.sh`, Redis install, version management) remains a manual/after step, exactly as today — the adaptor only guarantees SSH reachability with the global identity.
2. **Security group** `cachecloud-redis-sg` per VPC, created idempotently by `ensureSecurityGroup`: ingress tcp/22 from `cpa.bootstrap.allow-ssh-cidrs` (cachecloud-web nodes, plus the adaptor when SSH probing is enabled); ingress tcp/6379–65535 from `cpa.bootstrap.allow-redis-cidrs` (cachecloud-web nodes and application CIDRs — Redis servers, sentinels, cluster bus, migrations); ingress all protocols from the subnet CIDR; egress all.
3. **SSH readiness probe**: after the VM reports `RUNNING`, the poller tries `Socket.connect(privateIp:22, 3 s)` each tick until open (≤ `ssh-probe-timeout-minutes`); only then `CREATE_VM` becomes `SUCCESS`, so phase 10 can register the host immediately.

On Alibaba Cloud the `RunInstances.Password` parameter is deliberately **not** used for the CacheCloud user (per-image complexity rules); user-data is the single mechanism that creates `cachecloud-open`. On AWS, Linux AMIs ship with password SSH disabled, which `ssh_pwauth: true` + `chpasswd` re-enables (in password mode only).

4. **SSH key pair strategy** (design §3.17). CacheCloud keeps its **global** key pair: private key `/opt/ssh/id_rsa` on the cachecloud-web host (`cachecloud.ssh.auth.type=2`), public key (`id_rsa.pub`) handed to the adaptor as `cpa.bootstrap.ssh-public-key`. The adaptor never sees a private key: it **imports** the public key into each region as the provider key pair `cachecloud-web` (AWS `describeKeyPairs`/`importKeyPair`, Alibaba Cloud `DescribeKeyPairs`/`ImportKeyPair`; idempotent by fingerprint; a taken name → `cachecloud-web-<fp8>`, never overwritten) via `SshKeyPairService` → `CloudProvider.ensureSshKeyPair(...)`, binds it at launch (`KeyName` / `KeyPairName`), and the user-data writes the same key into `~cachecloud-open/.ssh/authorized_keys`. `cachecloud-web` logs in with its existing key — no change to its SSH layer. Key pairs *created* by the cloud (`createKeyPair`) are not used: per-host private keys would require per-host key storage and a redesign of `SSHTemplate`/pool/`PortGenerator` (single-identity today). Password mode: the pair is still imported/bound when a public key is configured; without one, Alibaba Cloud's "explicit credential" rule is satisfied with a generated, discarded `Password` (verify). Rotation = CacheCloud-side (`ssh-keygen -t rsa -b 4096` new pair — RSA only, cachecloud-web cannot load ed25519 → new env → append the new public key over SSH to existing VMs → swap private key).

## 11. Provider implementations — API mapping

| Capability | Alibaba Cloud (ECS `20140526`, VPC `20160428`) | AWS (EC2, SDK v2) |
|---|---|---|
| Verify credential / caller identity | STS `GetCallerIdentity` (`AccountId`, `Arn`, `UserIdentityType`); fall back to `DescribeRegions` if unavailable | `StsClient.getCallerIdentity()` (`Account`, `Arn`, `UserId`) |
| Static credentials | `credentials-java` `Config.type = access_key` / `sts` (+`securityToken`) | `StaticCredentialsProvider` with `AwsBasicCredentials` / `AwsSessionCredentials` |
| Assume role (auto-refresh) | `Config.type = ram_role_arn` + `roleArn`, `roleSessionName`, `externalId`, `policy`, `roleSessionExpiration` | `StsAssumeRoleCredentialsProvider` (`sts` artifact) with `refreshRequest(AssumeRoleRequest{roleArn, roleSessionName, externalId, durationSeconds, policy})`, `asyncCredentialUpdateEnabled(true)` |
| Runtime identity | `new Client()` default chain (`ALIBABA_CLOUD_*` env, `~/.alibabacloud/credentials`, `ecs_ram_role`, `oidc_role_arn`) | `DefaultCredentialsProvider.create()` (env/system props, shared file, ECS container, EC2 instance profile, `AWS_WEB_IDENTITY_TOKEN_FILE`) |
| Regions / zones | `DescribeRegions` / `DescribeZones(RegionId)` | `describeRegions(allRegions=false)` / `describeAvailabilityZones` |
| Instance types | `DescribeAvailableResource(DestinationResource=InstanceType, ZoneId, InstanceChargeType=PostPaid)` for zone availability + `DescribeInstanceTypes` (`Cpu`, `Memory`, `CpuArchitecture` — verify) | `describeInstanceTypeOfferings(LocationType=availability-zone)` + `describeInstanceTypes` (`VCpuInfo.DefaultVCpus`, `MemoryInfo.SizeInMiB`, `ProcessorInfo.SupportedArchitectures`) |
| Images | `DescribeImages(ImageOwnerAlias=system, OSType=linux, Platform∈{CentOS,Ubuntu})` (+ `Architecture` — verify) | `describeImages(Owners=<configured ids>, Filters state=available; architecture=x86_64 unless cpa.vm.allow-arm64)` |
| VPC create / delete / list | `CreateVpc` / `DeleteVpc` / `DescribeVpcs` | `createVpc` / `deleteVpc` / `describeVpcs` |
| Subnet create / delete / list | `CreateVSwitch` / `DeleteVSwitch` / `DescribeVSwitches` | `createSubnet` / `deleteSubnet` / `describeSubnets` |
| Security group | `CreateSecurityGroup(VpcId)`, `AuthorizeSecurityGroup` (ingress), `DescribeSecurityGroups` | `createSecurityGroup(VpcId)`, `authorizeSecurityGroupIngress`, `describeSecurityGroups` |
| SSH key pair (CacheCloud's public key, imported) | `DescribeKeyPairs(KeyPairFingerprint)`, `ImportKeyPair(KeyPairName, PublicKeyBody)`, `RunInstances(KeyPairName)` | `describeKeyPairs(KeyNames)` → `KeyFingerprint`, `importKeyPair(KeyName, PublicKeyMaterial)`, `runInstances(KeyName)` |
| Create VMs | `RunInstances(InstanceChargeType=PostPaid, ZoneId, VSwitchId, SecurityGroupId, UserData(b64), SystemDisk.Size, DataDisk.N.Size, Amount, ClientToken)` | `runInstances(ImageId, InstanceType, Min=Max=count, ClientToken, UserData, BlockDeviceMappings, TagSpecifications)`; to control public IP use `NetworkInterfaces(DeviceIndex=0, SubnetId, Groups, AssociatePublicIpAddress)` **instead of** top-level `SubnetId`/`SecurityGroupIds` |
| List / get VMs | `DescribeInstances(InstanceIds=[…])` → `PrivateIpAddress.IpAddress[]`, `Status`, `Cpu`, `Memory` | `describeInstances(Filters instance-id=…)` → `Reservations→Instances` |
| Start / stop / reboot | `StartInstance` / `StopInstance(ForceStop, StoppedMode=StopCharging)` / `RebootInstance(ForceStop)` | `startInstances` / `stopInstances(Force)` / `rebootInstances` |
| Delete VM | `DeleteInstance(Terminate=true)` | `terminateInstances` |
| Idempotency token | `ClientToken` = operation id | `ClientToken` = operation id |
| "Gone" after release | instance vanishes from `DescribeInstances` | `terminated`, later vanishes |

Error handling: SDK exceptions (`com.aliyun.tea.TeaException`, `software.amazon.awssdk.services.ec2.model.Ec2Exception`) → `ProviderException(providerCode, code, message)`; throttling (`Throttling`, `Throttling.User`, `RequestLimitExceeded`) inside the poller → skip this tick instead of failing the operation.

## 12. Asynchronous operations & poller

- Every mutating cloud call goes through `OperationService.submit(action, …)`: checks no other `RUNNING` operation exists for the resource (409), inserts the operation (`PENDING`), runs the synchronous part (`ProviderException` → operation `FAILED`; for create-type actions nothing was created, so the caller gets 422), back-fills `resource_id`, sets `RUNNING`, returns the operation (202).
- `OperationPoller` — `@Scheduled(fixedDelayString="${cpa.operation.poll-interval-ms:10000}")`:
  1. load ≤ 50 `RUNNING` operations ordered by `update_time`; operations whose credential is `STS_TOKEN` and already expired are marked `FAILED(CREDENTIAL_EXPIRED)` without a cloud call; group the rest by `(credentialId, regionId)`;
  2. one `listInstances(ids)` per group (for batch `CREATE_VM`, load all VMs by `cloud_vm.create_operation_id = op.id`); update `cloud_vm.status`, `private_ip`, `cpu`, `memory_gb`, `disk_gb`;
  3. per operation: `CREATE_VM` succeeds only when **every** VM in the batch reaches `RUNNING` (+ SSH probe unless disabled); single-VM ops complete when `status == target_status`; `TERMINATED`/gone on delete ⇒ `SUCCESS`; `create_time` older than `timeout-minutes` ⇒ `FAILED(TIMEOUT)` (never `update_time`, which `touch` refreshes each tick); `reboot` ⇒ `SUCCESS` on API acceptance (set by `submit`, never polled);
  4. VPC/subnet operations poll `listVpcs`/`listSubnets` until `Available` (create) or gone (delete);
   5. on completion clear `cloud_vm.target_status`;
   6. every terminal transition calls `OperationWaitRegistry.complete(id, op)` → long-polling callers return immediately (`DeferredResult`, register-then-recheck to avoid lost wake-ups; max wait `cpa.operation.wait-max-seconds`).
- Single-instance assumption: default single-thread scheduler, no JVM locking. HA later: `SELECT … FOR UPDATE SKIP LOCKED` (MySQL 8) on `cloud_operation` — out of scope.
- Cloud throttling → skip the tick (back-off); repeated failures surface as `FAILED(TIMEOUT)` with the last provider message.

## 13. `cachecloud-web` integration (phase 10)

**Configuration** (`application-{local,test,online,open}.yml`, bound by `@ConfigurationProperties(prefix="cachecloud.cloud.adaptor")` in `configuration/CloudAdaptorConfig.java`):

```yaml
cachecloud:
  cloud:
    adaptor:
      base-url: http://127.0.0.1:8081          # co-located: the adaptor runs on the same VM (loopback)
      access-key: cachecloud-web
      secret-key: ${CPA_CLIENT_CACHECLOUD_WEB_SECRET}
      connect-timeout-ms: 3000
      read-timeout-ms: 45000                   # > long-poll waitSeconds (30)
      home-vpc-id: vpc-bp1xxxx                 # same-VPC pre-check (integration design §3.5); mirrors cpa.network.home.vpc-id
      home-region-id: cn-hangzhou
      allowed-vpc-ids: []                      # mirrors cpa.network.allowed-vpcs
      defaults:                                # launch preselections per provider (validated by the adaptor at preview)
        aliyun: { instanceType: ecs.g7.large, zoneId: cn-hangzhou-i }
        aws:    { instanceType: m6i.large,      zoneId: us-east-1a }
        docker: { instanceType: dev-2vcpu-4gb,  zoneId: devnet-1 }
```
**Deployment topology (production)**: `cachecloud-web` and the adaptor are two `systemd` units on **one VM inside the home VPC**; the adaptor binds `127.0.0.1:8081/8889`; `enforce-mode=strict` makes the adaptor refuse any VM in another VPC/region (`VPC_MISMATCH`) and verify its own host identity against the cloud instance metadata at startup (integration design §3.5, adaptor design §3.16).
`cachecloud-web` *is* resource-filtered, but `${CPA_CLIENT_CACHECLOUD_WEB_SECRET}` has no matching Maven/system property, so it survives; double-check with `unzip -p target/cachecloud-web.war WEB-INF/classes/application-local.yml` after the build.

**Client** — `web/util/HmacSigner.java` (same algorithm/constants as the adaptor; a deliberate ~60-line duplication, noted in both readmes) and `web/service/impl/CloudProviderAdaptorClient.java` (`RestTemplate` + `HttpComponentsClientRequestFactory` + `ClientHttpRequestInterceptor` signing `request.getURI().getRawPath()` and adding the four headers + no-throw `ResponseErrorHandler` so 4xx/5xx JSON envelopes are deserialized into `CloudAdaptorException(httpStatus, code, message, data)`; typed methods for the endpoints used; DTOs in `web/vo/cloud/`).

**Host-pool mapping** (`web/service/CloudVmService.java` / `impl/CloudVmServiceImpl.java`):

| `machine_room` / `machine_info` field | Source |
|---|---|
| `machine_room.name` (looked up among `machineRoomDao.getEffectiveRoom()` by name; created via `machineDeployCenter.addMachineRoom` if missing; **≤ 20 chars** because `machine_info.room` is `varchar(20)`) | `zoneId` for clouds (e.g. `cn-hangzhou-i`, `us-east-1a`), `docker-devnet-1` locally (`roomLevel=region` → `regionId`) |
| `machine_room.operator` / `ip_network` (≤ 32 chars) / `status` / `desc` | provider label (`阿里云` / `AWS` / `本地Docker`) / subnet or primary VPC CIDR / `1` / `auto-created by cloud-provider-adaptor (<provider> <regionName> <zoneId>)` |
| `MachineInfo.ip` / `room` | `privateIp` / room **name** |
| `mem` / `cpu` / `disk` | `memoryGb` / `cpu` / `diskGb` |
| `virtual` / `realIp` / `k8sType` | `1` / `""` / `0` |
| `type` / `useType` / `collect` / `available` | `MachineInfoEnum.TypeEnum.REDIS_NODE` (0) / request (default 0 = Redis专用) / `1` / `1` |
| `disType` | `0` centos, `1` ubuntu (from `osType`), default `0` |
| `groupId` | adaptor `cloud_vm.id` narrowed to `int` (`int(11)` column; `0` if > `Integer.MAX_VALUE`; informational only) |
| `extraDesc` | `cloud-provider-adaptor vmId=<id> provider=<code> region=<r> zone=<z> role=<PRIMARY\|REPLICA\|SENTINEL\|ANY> instanceId=<id>` |
| `sshUser` / `sshPasswd` / `serviceTime` / `modifyTime` / `warn` | `ConstUtils.USERNAME` / `ConstUtils.PASSWORD` / now / now / `1` — identical to `MachineManageController.doAdd` |

**Orchestration** — two resumable task-flow jobs on the existing `task_queue`/`BaseTask` framework (new package `task/tasks/cloud/`, `app_id = -1`, `TaskService.addCloudVmProvisionTask/addCloudVmReleaseTask`, new `TaskConstants` keys/timeouts):
- `CloudVmProvisionTask`: `init → submitProvision → waitOperation (long poll waitSeconds=30, ≤ 30 min) → checkSsh (real SSH login with CacheCloud's global identity, retries) → registerMachine (per VM, idempotent via registeredIps) → showResult`. Resume keys (`operationId`, `vmIds`, `registeredIps`) live in `paramMap`.
- `CloudVmReleaseTask`: `init → checkNoInstances (never bypassed) → unregisterMachine → deleteVm → waitOperation → showResult`.
- `CloudVmService.preview(req)`: same-VPC pre-check against `home-vpc-id`/`allowed-vpc-ids` (production) → fill preselections from `defaults.<provider>` → `POST /v1/vms/estimate` (authoritative eligibility, per-role zone/subnet slots + cost) → `ProvisionPreview`.
- `CloudVmService.planDeploy(req)`: zone-labeled primary/replica/sentinel affinity placement (integration design §5.4) matching `machine_info.rack` (`zoneId`) and `extra_desc` `role=` labels, enforcing cross-AZ anti-affinity (`replica.rack != primary.rack`) and returning `DeployInfo` pairs + actionable per-`(zoneId, role)` `shortfalls[]`.
- `CloudVmService.registerToHostPool(vmId, useType)`: VM must be `RUNNING` with a private IP → conflict check on an online `machine_info` row of another VM → SSH login check (`ls / | wc -l`) → ensure room → `machineDeployCenter.addMachine(info)` (upsert on ip) → adaptor `PUT /v1/vms/{id}/host-pool {REGISTERED}`.
- `CloudVmService.unregisterFromHostPool(vmId)`: reject if `machineCenter.getMachineInstanceInfo(ip)` is non-empty → `machineDeployCenter.removeMachine` → write-back `REMOVED`.
- Optional consistency hook: `MachineManageController.doDelete` calls `cloudVmService.notifyMachineRemoved(ip)` (write-back `REMOVED`, best effort).
- Room naming (≤ 20 chars): `roomLevel=zone` (default) → `zoneId` (locally `docker-devnet-1`); `roomLevel=region` → `regionId` (locally `docker-local`).

**Controller** — `web/controller/CloudVmManageController.java`, `@RequestMapping("manage/cloudVm")`, extends `BaseController`, JSON via `sendMessage` using `GeneralResponse<T>`: `GET /providers`, `/credentials`, `/regions`, `/zones`, `/specs`, `/images`, `/launchSettings`, `/vpcs`, `/subnets`, `/list`, `/detail`, `/operation`, `/task`; `POST /launchSettings`, `/preview`, `/provision` (→ `{taskId}`), `/planDeploy` (zone-labeled primary/replica placement), `/register` (sync), `/unregister`, `/release` (→ `{taskId}`). Add `<mvc:mapping path="/manage/cloudVm/*"/>` (and `/manage/cloudVm/**`) to the `ManageUserLoginInterceptor` block in `spring/spring-mvc.xml`. Full endpoint table, flows, connectivity matrix and failure handling: integration design doc §4, §5.4, §6–§10.

No template/UI changes; `EnvUtil.isDev` is irrelevant because everything here is user-triggered, not scheduled.

## 14. Testing & verification

**Unit tests (new module only; surefire enabled there)** — JUnit 4 + Mockito from `spring-boot-starter-test`:
- `HmacSignerTest`: fixed vector (known key/body → known Base64 signature; the same vector is copied into a comment in `cachecloud-web`'s `HmacSigner`), expired timestamp, nonce reuse, tampered body/path, empty-body hash.
- `CredentialCipherTest`: round trip, unique IVs, wrong key → `AEADBadTagException`, `v1:` prefix, malformed input.
- `AwsModelMapperTest` / `AliyunModelMapperTest`: every status row of §7, with and without action context; arch fields and the name-prefix fallback.
- `InstanceSpecSelectorTest` (ported matrix), `LaunchRequestValidatorTest` (all problems at once, image by id/name, arch mismatch, disk bounds), `PriceTableTest` (unknown → null), `InstanceCatalogServiceTest`, `ZonePlannerTest`.
- `CloudInitUserDataTest`: placeholders replaced, no `{{` left, password mode omits `ssh_authorized_keys`, keypair mode omits `chpasswd`, Base64 round trip, the key lands in the bootstrap user's `authorized_keys`.
- `SshKeyPairServiceTest` (mocked `CloudProvider`): import once then cached per (credential, region); same fingerprint → reuse; taken name with different fingerprint → `cachecloud-web-<fp8>`, never overwrite/delete; `import-key-pair=false` → no provider call; only fingerprints logged.
- `OperationPollerTest`: `MockCloudProvider` + mocked DAOs — create reaches `SUCCESS` only after `RUNNING` **and** SSH probe; timeout → `FAILED(TIMEOUT)`; delete + gone → `SUCCESS`; in-flight operation of an expired `STS_TOKEN` credential → `FAILED(CREDENTIAL_EXPIRED)` with zero provider calls.
- `CredentialServiceTest`: masking, `null` secret on update keeps old ciphertext, delete guard → 409, duplicate fingerprint → 409, per-`authType` validation matrix (required / forbidden fields, ARN formats), `STS_TOKEN` expiry guard (`CREDENTIAL_EXPIRED`, `CREDENTIAL_EXPIRING`, `expiresSoon`), verify-on-create persists nothing when the cloud rejects.
- `AwsClientFactoryTest` / `AliyunClientFactoryTest`: each `authType` yields the expected SDK provider type (`StaticCredentialsProvider` holding `AwsSessionCredentials` for `STS_TOKEN`, `StsAssumeRoleCredentialsProvider` for `ASSUME_ROLE`, `DefaultCredentialsProvider` for `RUNTIME_IDENTITY`; `credentials-java` `Config.type` values) — constructed without network calls; cache key changes when any secret field changes; `evict` closes providers.
- `SecretFingerprintTest` / `AuditLogServiceTest` (Mockito): fingerprint is stable per `(provider, authType, accessKeyId)` and reveals nothing reversible; every credential action writes exactly one masked audit row.
- `CloudProviderRegistryTest`: lookup by code, unknown → `400 INVALID_PARAM`.

**Manual verification** (each phase has a checklist in §17): local run with `MockCloudProvider` (`cpa.mock.enabled=true`) and the curl helper in the appendix; one real-account smoke test per provider in phase 6 / 7 (credential verify → regions → zones → specs → images → create VM → poll to `SUCCESS` → SSH into it as the bootstrap user → stop → start → delete).

**CI parity:** `mvn -B package` on JDK 8 must compile the module (SDKs are Java-8 compatible; kotlin-stdlib from the Aliyun SDK targets 1.8 — verify with `mvn dependency:tree` and `javap -v` on one class if in doubt).

## 15. Risks & mitigations

| # | Risk | Mitigation |
|---|---|---|
| 1 | SDK transitive conflicts (okhttp4/kotlin/gson from Aliyun, Netty from AWS if `netty-nio-client` leaks in) | standalone jar; `url-connection-client` only; `dependency:tree` check is a phase-0/6/7 verification step |
| 2 | Aliyun / AWS status spellings differ from this document | mappers are isolated per provider and unit-tested; confirm in the real-account smoke test |
| 3 | Password SSH disabled on custom images | user-data forces `PasswordAuthentication yes` and restarts sshd; keypair mode as alternative; smoke test includes an SSH login |
| 4 | `runInstances` public-IP attribute ignored when `SubnetId` is passed at top level (AWS) | use `NetworkInterfaces` whenever `assignPublicIp` is set (§11) |
| 5 | Cloud API throttling with many VMs | poller groups by (credential, region) and calls `listInstances(ids)` once per group; TTL caches for metadata; skip tick on throttle |
| 6 | Deleting a VM that is still in the host pool | `host_pool_status == REGISTERED` → 409 unless `force`; `cachecloud-web` unregisters first |
| 7 | `machine_info.ip` is `varchar(16)` | IPv4 only; reject VMs with no private IPv4 at registration time |
| 8 | Prepaid instances cannot be released via API | `chargeType` must be `PostPaid` (400 otherwise) |
| 9 | Resource filtering would strip `${…}` placeholders | no filtering in the new module (explicitly in the pom review checklist) |
| 10 | Master key / secrets leak through logs | `toString` masking, no body logging for credential endpoints, `request_json` whitelist; code review item |
| 11 | Local JDK 21 vs CI JDK 8 | build with JDK 11 locally; module has no `war` goal so even JDK 21 works, but CI parity is checked with the full reactor build |
| 12 | Two HMAC implementations drift | shared test vector in both `HmacSigner` classes; documented in both readmes |
| 13 | `STS_TOKEN` credentials are static for the SDK and expire (typ. 15 min–12 h) | expiration stored and enforced (§9); operations need ≥ timeout-minutes remaining; `expiresSoon` flag + warning log; poller fails in-flight ops instead of calling the cloud with a dead token |
| 14 | Session tokens are large (AWS: "make no assumptions about the maximum size") | `security_token varchar(8192)` encrypted; request/response bodies sized for it; `MinimumSessionTokenSize` not used |
| 15 | Cross-account `ASSUME_ROLE` without `ExternalId` → confused-deputy problem | AWS: `externalId` auto-generated when omitted and mandatory for foreign-account ARNs; trust-policy template endpoint shows the `sts:ExternalId` condition (same approach as the reference project's `verifyCode`) |
| 16 | `DurationSeconds` above the role's max session duration → `ExpiredToken`/validation error from STS | default 3600; the SDK error surfaces as `422 PROVIDER_ERROR` with the STS message on create (verify-on-create) |
| 17 | `ASSUME_ROLE` refresh failure (trust policy removed, key rotated) blocks `resolveCredentials()` indefinitely | `asyncCredentialUpdateEnabled(true)` + per-request SDK timeouts; `reset` endpoint to evict; verify endpoint to re-check; alert via `last_verify_ok` |
| 18 | `credentials-java` has no "runtime identity + assume role" chaining for Alibaba Cloud | `ASSUME_ROLE` with `baseSource=RUNTIME` rejected (400) on Alibaba Cloud in v1; documented in §16 |
| 19 | A VM is created in a VPC/region CacheCloud cannot reach (orphaned, billable, unusable) | `NetworkGuard` strict in `online`: declared home network (`cpa.network.home.*`) verified against cloud instance metadata at startup, every create/estimate/subnet call checked **before** any cloud call (`409 VPC_MISMATCH`); cachecloud-web pre-checks in `preview`; `registerToHostPool` SSH check is the last line of defence (design §3.16, integration §3.5) |
| 20 | Co-located deployment makes the ops host a single point for cloud-VM features | adaptor outage only disables provisioning/release; existing Redis management in `cachecloud-web` is unaffected; `systemd Restart=always`; split deployment remains possible with `home.*` describing cachecloud-web's host |
| 21 | Instance type valid in the API but not available in the zone (stock-out), or arm64 type with x86 image | per-zone catalog (`DescribeAvailableResource` / `describeInstanceTypeOfferings`), `eligible` flag, arch guard (`cpa.vm.allow-arm64=false`), vCPU floor; all problems reported in one 400 (design §3.7) |
| 22 | Provider key pair name `cachecloud-web` already exists in a region with a different key (other system), or `RunInstances` without an explicit credential is rejected (Alibaba Cloud) | import is idempotent by fingerprint and falls back to `cachecloud-web-<fp8>`, never overwriting; Alibaba Cloud rule satisfied by the bound pair, else by a generated discarded `Password` (verify); SSH login is still verified by the probe and `registerToHostPool` |

## 16. Open questions (answer before or during phase 1)

1. Should `cachecloud-web` register VMs **automatically** once `CREATE_VM` succeeds (adaptor pushes nothing today; the web side would need a scheduled poller that `EnvUtil.isDev` would disable locally)? Default in this plan: **manual** `register` call.
2. Which SSH mode do production deployments use — password or public key (`cachecloud.ssh.auth.type`)? Drives `cpa.bootstrap.ssh-mode` and the smoke test.
3. Should the adaptor be reachable only from `cachecloud-web` (network policy), or also by ops scripts? Affects `allowed-cidrs` and whether a second access key for "ops" is issued.
4. Tag/`extra_desc` naming convention for cloud VMs in `machine_info` (§13 proposes one).
5. Region for AWS metadata calls in cn partitions (`aws.default-region`) and the Ubuntu owner id to configure there.
6. **Alibaba Cloud `ASSUME_ROLE` from the runtime identity**: `credentials-java` only offers `ram_role_arn` with explicit ak/sk, so a BYOC-style "adaptor's ECS RAM role assumes the customer's role" is not supported there in v1 (400). Options if needed: (a) run the adaptor with a dedicated RAM user key (`baseSource=STORED`), (b) have the customer trust the adaptor's account directly and use `RUNTIME_IDENTITY`, (c) implement the chain manually with an STS `AssumeRole` call from `new Client()` — decide after checking whether a newer `credentials-java` supports provider chaining.
7. **Who issues `STS_TOKEN` credentials today?** If an internal broker already hands out temporary credentials, the planned `PUT /v1/credentials/{id}` refresh by the caller is enough; if not, `ASSUME_ROLE`/`RUNTIME_IDENTITY` cover the use case and `STS_TOKEN` is mainly for importing externally-obtained triples.
8. Default `roleSessionDurationSeconds` (3600 proposed) and whether AWS `sts` should be called through a regional endpoint (`aws.sts-region`) or the global one.
9. **Docker local mode as the default `local` profile** (`cpa.docker.enabled=true` + `poll-interval-ms=2000`) — proposed yes; it needs a Linux Docker host. For macOS/Windows developers: should the compose file also build a `cachecloud-web` image (war on Temurin 8) so the whole stack, including CacheCloud, runs on `cpa-devnet`? (Proposed: yes, as a stretch in phase 2b.)
10. **Redis binaries for the local repository container** (`cpa-dev-repo`): they are not in the repo (size/licensing); the runbook documents copying the same tarballs that `system_resource` references. Confirm this is acceptable or decide on an internal download URL.
11. **Long polling bounds**: `waitSeconds` max 30 s (fits nginx/SLB defaults of 60 s) and the cachecloud-web client read timeout 45 s — confirm against the production reverse-proxy idle timeout.
12. **Same-VPC rule strictness**: proposed `strict` in `online` (refuse + refuse-to-start on identity mismatch), `warn` in `test`, `off` in `local`. Confirm (a) the production ops host is a cloud VM (so the instance-metadata self-check works: Alibaba Cloud `100.100.100.200` metadata `vpc-id`/`region-id`, AWS IMDSv2 `vpc-id` — endpoints to verify) or bare metal (declarative only), (b) whether any peered VPC must be supported from day one (`allowed-vpcs`), (c) the vCPU floor value (`cpa.vm.min-vcpu=2`) and whether arm64 should ever be enabled (needs arm Redis builds in the resource repository).
13. **SSH mode in production**: keypair (recommended: CacheCloud's existing `/opt/ssh/id_rsa`, **RSA** — cachecloud-web's MINA sshd cannot load ed25519 private keys because `eddsa` is only an optional dependency; imported as `cachecloud-web` per region; private key never leaves the host) vs password (`cachecloud.ssh.auth.type=1`); who owns key rotation (adaptor design §3.17 procedure). Resolved: the SSH login user is always `cachecloud.machine.ssh.name` — `cachecloud.public.user.name` is loaded but never used by the SSH code.

## 17. Implementation plan

> **Sequencing is defined in `docs/plans/2026-12-01-milestones.md`** (local dev model first: M0 secure skeleton → M1 docker "local cloud" → M2 VM lifecycle on containers → M3 cachecloud-web integration + full local loop → M4 feature completion → M5 Alibaba Cloud → M6 AWS + production). The phases below are **work packages** with their files and verification; they are unchanged in content, only executed in milestone order (mapping table in the milestone doc §10).

Every task: create/modify the listed files, run the verification, commit (lowercase short message per repo convention). Chinese comments in code. Each new package gets a `package-readme.md` (repo convention).

### Phase 0 — Scaffold
**Files:** Modify `pom.xml` (root, add module). Create `cloud-provider-adaptor/pom.xml`, `src/main/java/com/sohu/cache/cloud/CloudProviderAdaptorApplication.java`, `src/main/java/com/sohu/cache/cloud/package-readme.md`, `src/main/resources/application.yml`, `application-local.yml`, `application-test.yml`, `application-online.yml`, `logback-spring.xml`, `sql/1.0.sql`, `README.md`.
**Steps:** add module to root pom → write pom (§4; no filtering, surefire on, repackage; AWS BOM artifacts `ec2`, `sts`, `url-connection-client`; `credentials-java` declared) → app class → yml (§5) → logback (copy structure from `cachecloud-web/src/main/resources/logback-spring.xml`, app name `cloud-provider-adaptor`) → SQL script (§6, incl. `cloud_credential` auth-type columns and `cloud_audit_log`) → apply SQL to local MySQL.
**Verify:** `mvn -q -pl cloud-provider-adaptor clean package` → jar exists; `CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) CPA_CLIENT_CACHECLOUD_WEB_SECRET=x java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar` starts (fails fast on missing env — test that too) and `curl -s localhost:8889/actuator/health` → `{"status":"UP"}`.

### Phase 1 — Foundation
**Files:** `common/ApiResponse.java`, `ErrorCode.java`, `CpaException.java`, `PageResult.java`, `GlobalExceptionHandler.java`, `RequestIdFilter.java`; `config/CpaProperties.java`, `StartupValidator.java`, `SwaggerConfig.java`; `crypto/CredentialCipher.java`; `security/HmacSigner.java`, `NonceCache.java`, `CachedBodyRequestWrapper.java`, `HmacAuthFilter.java`; tests `HmacSignerTest`, `CredentialCipherTest`; `docs/plans/README` n/a — helper script `cloud-provider-adaptor/script/cpa-curl.sh`.
**Steps (TDD for signer + cipher):** write `HmacSignerTest` with the fixed vector → run, fails → implement `HmacSigner` → passes; same for `CredentialCipherTest`/`CredentialCipher`; then `ApiResponse`/`ErrorCode`/`GlobalExceptionHandler`; `CpaProperties` + `StartupValidator`; `NonceCache`, `CachedBodyRequestWrapper`, `HmacAuthFilter` (registered via `FilterRegistrationBean`, order first; bypass list §8.1); `SwaggerConfig` (Docket `/v1/**`); `cpa-curl.sh` (appendix).
**Verify:** `mvn -q -pl cloud-provider-adaptor test` green; `GET /v1/providers` without headers → 401 `UNAUTHORIZED`; with `cpa-curl.sh` → 404 (no controller yet) but **not** 401; `swagger-ui.html` loads.

### Phase 2 — SPI & mock
**Files:** `provider/model/*.java` (§7, incl. `CloudCredential` with all `authType` fields and `CallerIdentity`), `provider/CredentialAuthType.java`, `provider/CloudProvider.java`, `CloudProviderRegistry.java`, `ProviderException.java`, `provider/CredentialClientRegistry.java` (cache + evict + close), `provider/mock/MockCloudProvider.java`, `provider/package-readme.md`, `provider/mock/package-readme.md`; test `CloudProviderRegistryTest`.
**Verify:** test green; with `cpa.mock.enabled=true`, `GET /v1/providers` returns `mock` with all four `authTypes`.

### Phase 2b — Docker provider (local dev mode; design §3.12, §12.2)
**Files:** `provider/docker/DockerCloudProvider.java`, `DockerEngine.java` (interface), `DockerCliEngine.java` (`docker` CLI via `ProcessBuilder`, JSON `--format`, `cpa.docker.cli-timeout-ms`), `FakeDockerEngine.java` (test), `DockerModelMapper.java`, `DockerBootstrap.java` (env-based cloud-init equivalent), `IpAllocator.java`, `provider/docker/LocalController.java` (`GET /v1/local/status`, `POST /v1/local/reset`), `provider/docker/package-readme.md`; `docker/dev-vm/Dockerfile`, `docker/dev-vm/entrypoint.sh`, `docker/docker-compose.yml` (mysql, redis, `cpa-dev-repo` nginx; declares & creates bridge network `cpa-devnet` with `172.28.0.0/24`), `docker/README.md`; `config/StartupValidator.java` (refuse docker mode on non-local profiles); `credential` seeding of `local-docker`; tests `DockerModelMapperTest`, `IpAllocatorTest`, `DockerBootstrapTest`, `DockerCloudProviderTest`.
**Verify:** unit tests green with `FakeDockerEngine`; on a Linux box with Docker: `docker build -t cpa-dev-vm:ubuntu-22.04 cloud-provider-adaptor/docker/dev-vm` → start with `local` profile → `GET /v1/local/status` shows image + network + CLI version → `POST /v1/vms` (docker body in design §12.2) → `RUNNING` at `172.28.0.11` within one 2 s tick, SSH probe ok → `ssh cachecloud-open@172.28.0.11` works → `stop`/`start` keep the IP → `delete` removes the container → `POST /v1/local/reset` cleans up; starting with `--spring.profiles.active=online --cpa.docker.enabled=true` fails fast.

### Phase 3 — Credentials & metadata
**Files:** `credential/entity/CloudCredential.java`, `credential/dao/CloudCredentialDao.java` + `resources/mapper/CloudCredentialDao.xml`, `credential/dao/CloudAuditLogDao.java` + `resources/mapper/CloudAuditLogDao.xml` + `entity/CloudAuditLog.java`, `credential/CredentialService.java` (validation matrix per `authType`, encrypt/decrypt, masking, `SecretFingerprint`, expiry guard, verify-on-create, audit), `credential/AssumeRoleTemplateService.java` (AWS/Alibaba Cloud trust-policy + least-privilege policy JSON), `CredentialController.java`, DTOs in `credential/dto/`, `provider/MetadataService.java` (Guava TTL cache keyed by credential id + region) + `provider/MetadataController.java`, `provider/InstanceCatalogService.java` (per-zone availability + arch + eligibility + prices, design §3.7), `provider/PriceTable.java` + `resources/price-table.json`, `config/VmRules.java` (`cpa.vm.*`), `resources/mapper/CloudPrice*` n/a (prices live in the JSON file), package readmes; tests `CredentialServiceTest`, `SecretFingerprintTest`, `AuditLogServiceTest`, `InstanceCatalogServiceTest`, `PriceTableTest`.
**Verify:** tests green; via `cpa-curl.sh`: create one credential per `authType` (bodies in §8.3) → list shows masked values, `authType`, `expiresSoon` → `verify` returns a mock identity → `reset` and `assume-role-template` (AWS body contains `sts:ExternalId` with the credential's external id) → duplicate AK → 409 → `STS_TOKEN` with past `tokenExpiration` → 409 `CREDENTIAL_EXPIRED` → `regions`/`zones`/`specs`/`images` return mock data → delete an unreferenced credential succeeds; with mock VMs present → 409; `select action, detail from cloud_audit_log` shows masked entries only.

### Phase 4 — Network
**Files:** `network/entity/CloudVpc.java`, `CloudSubnet.java`, `network/dao/*Dao.java` + mappers, `network/NetworkService.java`, `VpcController.java`, `SubnetController.java`, `network/package-readme.md`.
**Verify:** mock: `POST /v1/vpcs` → 202 operation → poller (phase 5) completes it; `sync` adopts mock VPCs as `managed=0`; `DELETE` on a `managed=0` row → 409.

### Phase 5 — Operations (+ long polling)
**Files:** `operation/entity/CloudOperation.java`, `operation/dao/CloudOperationDao.java` + mapper, `operation/OperationService.java`, `OperationPoller.java`, `OperationWaitRegistry.java` (long-poll waiters, `DeferredResult`), `OperationController.java` (`waitSeconds`, `ids`/`waitFor`), `operation/package-readme.md`; tests `OperationPollerTest`, `OperationWaitRegistryTest`, `OperationControllerTest` (MockMvc async).
**Verify:** `OperationPollerTest` green (with a fake `CloudProvider` and mocked DAOs); `GET /v1/operations?status=RUNNING` lists the phase-4 operations and they finish; in docker mode `GET /v1/operations/{id}?waitSeconds=30` returns as soon as the poller completes the operation (measure: ≤ 2.5 s after container start) and a `waitSeconds=31` call → 400.

### Phase 6 — Alibaba Cloud provider
**Files:** `provider/aliyun/AliyunCloudProvider.java` (incl. `ensureSshKeyPair`: `DescribeKeyPairs`/`ImportKeyPair`, `RunInstances(KeyPairName)`), `AliyunClientFactory.java` (`credentials-java` `Config.type` per `authType` → `teaopenapi.models.Config.setCredential`; `ram_role_arn` with `externalId`/`policy`/`roleSessionExpiration`), `AliyunModelMapper.java`, `provider/CloudInitUserData.java` (shared renderer), `vm/SshKeyPairService.java`, `provider/model/SshKeyPairRef.java`, `provider/aliyun/package-readme.md`; tests `AliyunModelMapperTest`, `AliyunClientFactoryTest`, `CloudInitUserDataTest`, `SshKeyPairServiceTest`.
**Steps:** pin `aliyun.sdk.version` + `credentials-java` → factory on `CredentialClientRegistry` → `GetCallerIdentity` verify (fallback `DescribeRegions`) → metadata methods → network methods → VM methods → status mapper → user-data Base64 encoding; `dependency:tree` review.
**Verify:** unit tests green; **real-account smoke test** (checklist §14) including SSH login as the bootstrap user on a fresh ECS instance, plus one `ASSUME_ROLE` credential (`baseSource=STORED`) whose `verify` returns the assumed-role ARN.

### Phase 7 — AWS provider
**Files:** `provider/aws/AwsCloudProvider.java` (incl. `ensureSshKeyPair`: `describeKeyPairs`/`importKeyPair`, `runInstances(KeyName)`), `AwsClientFactory.java` (`StaticCredentialsProvider`/`AwsSessionCredentials`/`StsAssumeRoleCredentialsProvider`/`DefaultCredentialsProvider` per `authType`, per-(credential, region) `Ec2Client` cache, `StsClient` in `aws.sts-region`), `AwsModelMapper.java`, `provider/aws/package-readme.md`; tests `AwsModelMapperTest`, `AwsClientFactoryTest`.
**Verify:** unit tests green; real-account smoke test as in phase 6, plus: a `RUNTIME_IDENTITY` credential (adaptor started with env-var keys) and a cross-account `ASSUME_ROLE` credential with `baseSource=RUNTIME` + `externalId` created in a second test account via the `assume-role-template` documents (BYOC path of the reference project); an `STS_TOKEN` credential minted with `aws sts get-session-token` works until it expires and then yields `CREDENTIAL_EXPIRED`.

### Phase 8 — VM service & controller (+ instance-type rules, + network guard)
**Files:** `vm/entity/CloudVm.java`, `vm/dao/CloudVmDao.java` + mapper, `vm/VmBootstrapService.java`, `vm/SshProbe.java`, `vm/VmService.java`, `vm/VmController.java` (incl. `POST /v1/vms/estimate`, `POST /v1/prices/reload`), `vm/package-readme.md`; instance-type rules (design §3.7, ported from `~/ws/cloud-redis-manager`): `provider/InstanceSpecSelector.java`, `provider/LaunchRequestValidator.java`, `provider/ZonePlanner.java` (all pure); network guard (design §3.16): `vm/NetworkGuard.java`, `vm/InstanceMetadataDetector.java` (+ `aliyun`/`aws` metadata paths, 1 s timeout), `config/CpaProperties` (`cpa.network.*`, `cpa.vm.*`, `server.address` per profile), `StartupValidator` (strict ⇒ home network mandatory; declared vs detected mismatch ⇒ refuse to start); tests `InstanceSpecSelectorTest` (ported matrix), `LaunchRequestValidatorTest`, `ZonePlannerTest`, `NetworkGuardTest`, `InstanceMetadataDetectorTest`, `VmServiceTest`.
**Verify (mock):** `POST /v1/vms` count=2 → 202 with `vmIds` → operation `SUCCESS` within ~2 poll intervals → `GET /v1/vms/{id}` shows `RUNNING`, IPs, specs; `refresh=true` works; `sync` imports mock VMs; `stop`/`start`/`delete` go through operations; `delete` on a `REGISTERED` VM → 409, with `force` → 202. **Instance types:** `…/specs?zoneId=` shows `eligible`/`ineligibleReason` (docker: `dev-1vcpu-2gb` → `BELOW_FLOOR`, `dev-2vcpu-4gb-arm` → `ARCH_NOT_ALLOWED`); `POST /v1/vms` without `instanceType` selects `cpa.vm.default-instance-type.docker`; an unknown type + unknown image in one request → 400 listing **both** problems; `POST /v1/vms/estimate` returns `projectedMonthlyCost` (null when unknown). **Network guard:** with `--cpa.network.enforce-mode=strict --cpa.network.home.vpc-id=vpc-local --cpa.network.home.region-id=local`, `POST /v1/vms` with `vpcId=vpc-other` → 409 `VPC_MISMATCH` and no container created; `vpcId=vpc-local` succeeds; `POST /v1/vpcs` → refused; startup without `home.vpc-id` in strict mode → refuses to start.

### Phase 9 — Hardening & docs
**Files:** `provider/ProviderException` mapping (422 payload), throttle handling in `OperationPoller`, timeouts (`cpa.provider.default-timeout-ms`), `README.md` for the module (build/run/config/API summary/link to this plan), `package-readme.md` for every package, root `AGENTS.md` (module list, ports 8081/8889, build/test commands, "tests exist only in `cloud-provider-adaptor`"), root `README.md` one-line mention.
**Verify:** `mvn -B package` (JDK 11) builds the whole reactor; `mvn -pl cloud-provider-adaptor test` green; readmes reviewed against the code.

### Phase 10 — `cachecloud-web` integration (design: `docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md`)
**Files:** Modify `cachecloud-web/src/main/resources/application.yml` + `application-{local,test,online,open}.yml` (§13 block); create `configuration/CloudAdaptorConfig.java` (+ `CloudAdaptorProperties`), `web/util/HmacSigner.java`, `web/service/impl/CloudProviderAdaptorClient.java`, `web/vo/cloud/*.java`, `web/service/CloudVmService.java`, `web/service/impl/CloudVmServiceImpl.java`, `task/tasks/cloud/CloudVmProvisionTask.java`, `task/tasks/cloud/CloudVmReleaseTask.java` (+ `package-readme.md`), `web/controller/CloudVmManageController.java`, `exception/CloudAdaptorException.java`; modify `task/TaskService.java` + `task/impl/TaskServiceImpl.java` (`addCloudVmProvisionTask`, `addCloudVmReleaseTask`), `task/constant/TaskConstants.java` (param keys, timeouts), `web/controller/MachineManageController.java` (optional `notifyMachineRemoved` hook in `doDelete`), `spring/spring-mvc.xml` (interceptor mappings `/manage/cloudVm/*`, `/manage/cloudVm/**`), `web/package-readme.md`, `web/controller/package-readme.md`, `web/service/package-readme.md`, `web/vo/package-readme.md`, `task/package-readme.md`, `task/tasks/package-readme.md`, `configuration/package-readme.md`, `AGENTS.md`.
**Steps:** properties + `RestTemplate` bean with HMAC interceptor (read timeout 45 s for long polls, no-throw error handler) → `HmacSigner` (copy the adaptor's test vector into its Javadoc) → client + VOs (incl. `getOperation(id, waitSeconds)` and `waitOperations(ids, waitSeconds, waitFor)`) → `CloudVmService` (preview/provision/list-join/register/unregister/room mapping) → the two task classes (long-poll `waitOperation`; `waitFor=all` in the release task) + `TaskService` factories → controller → `spring-mvc.xml` → optional `doDelete` hook → readmes.
**Verify:** `mvn -B package` → war; `unzip -p cachecloud-web/target/cachecloud-web.war WEB-INF/classes/application-local.yml | grep secret-key` shows the untouched placeholder; **primary loop — adaptor in docker mode** (integration design §12.1 checklist): login at `/manage/login`; `GET /manage/cloudVm/providers` → `docker`; `POST /manage/cloudVm/provision` (count 2) → `taskId`; `/manage/task/flow?taskId=` shows `submitProvision → waitOperation` (long poll) `SUCCESS`, `checkSsh` `SUCCESS` (real SSH into `172.28.0.11/12`), `registerMachine` creating room `docker-devnet-1` and two `machine_info` rows (`select ip, room, mem, cpu, disk, virtual, type, use_type, dis_type, group_id, extra_desc from machine_info`); deploy a standalone Redis app on one VM (installed by `wget` from `cpa-dev-repo`); `release` with the instance running → task `ABORT`; after offlining → unregister (`available=0`, `REMOVED`) then delete `SUCCESS`, container gone; `POST /v1/local/reset` cleans up. **API-shape loop — in-memory mock**: `GET /manage/cloudVm/providers` → `mock`; `checkSsh` aborts on `192.0.2.x` with the config-mismatch hint; `waitSeconds>30` → 400 surfaced through the client.

## Appendix — HMAC curl helper (`cloud-provider-adaptor/script/cpa-curl.sh`)

```bash
#!/usr/bin/env bash
# 用法: CPA_AK=... CPA_SK=... bash cpa-curl.sh METHOD PATH ['JSON_BODY'] [BASE_URL]
set -euo pipefail
METHOD="$1"; PATH_Q="$2"; BODY="${3:-}"; BASE="${4:-http://127.0.0.1:8081}"
PATH_ONLY="${PATH_Q%%\?*}"   # 签名仅使用不含查询串的URI路径(§8.2)
TS="$(date +%s)"; NONCE="${CPA_NONCE:-$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)}"
BODY_HASH="$(printf '%s' "$BODY" | openssl dgst -sha256 -hex | awk '{print $NF}')"
SIG="$(printf '%s\n%s\n%s\n%s\n%s' "$METHOD" "$PATH_ONLY" "$TS" "$NONCE" "$BODY_HASH" | openssl dgst -sha256 -hmac "$CPA_SK" -binary | base64)"
ARGS=(-X "$METHOD" "$BASE$PATH_Q" -H "X-CPA-Access-Key: $CPA_AK" -H "X-CPA-Timestamp: $TS" -H "X-CPA-Nonce: $NONCE" -H "X-CPA-Signature: $SIG")
[ -n "$BODY" ] && ARGS+=(-H 'Content-Type: application/json' -d "$BODY")
curl -s "${ARGS[@]}"; echo
```
Examples: `CPA_AK=cachecloud-web CPA_SK=secret bash cpa-curl.sh GET /v1/providers`; `… bash cpa-curl.sh POST '/v1/credentials?verify=false' '{"name":"aliyun-prod","providerCode":"aliyun","authType":"AK_SK","accessKeyId":"LTAIabcd","accessKeySecret":"s3cret"}'`.

Environment variables summary: `CPA_CREDENTIAL_ENCRYPT_KEY` (`openssl rand -base64 32`), `CPA_CLIENT_CACHECLOUD_WEB_SECRET`, `CPA_BOOTSTRAP_SSH_PASSWORD` (password mode), `CPA_BOOTSTRAP_SSH_PUBLIC_KEY` (keypair mode); for `RUNTIME_IDENTITY` / `baseSource=RUNTIME` credentials the standard AWS (`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_REGION`, instance profile) and Alibaba Cloud (`ALIBABA_CLOUD_ACCESS_KEY_ID/SECRET`, `ALIBABA_CLOUD_SECURITY_TOKEN`, `ALIBABA_CLOUD_ECS_METADATA`, `~/.alibabacloud/credentials`) variables of the process hosting the adaptor.

## References

- AWS STS `AssumeRole` API (temporary credentials = access key + secret + session token; `ExternalId`, `DurationSeconds` 900–43200, inline `Policy`): https://docs.aws.amazon.com/STS/latest/APIReference/API_AssumeRole.html
- AWS SDK for Java 2.x credentials: https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials.html; `StsAssumeRoleCredentialsProvider` (auto-refresh, `refreshRequest(AssumeRoleRequest)`, must be closed): https://sdk.amazonaws.com/java/api/latest/software/amazon/awssdk/services/sts/auth/StsAssumeRoleCredentialsProvider.html
- Alibaba Cloud `credentials-java` (types `access_key`, `sts`, `ram_role_arn` with `externalId`/`policy`/`roleSessionExpiration`, `ecs_ram_role`, `oidc_role_arn`, default chain): https://github.com/aliyun/credentials-java
- Reference project: `~/ws/engula_serverless_controller` — `src/aws/AwsCaller.groovy` (per-credential/per-region client cache, `STSAssumeRoleSessionCredentialsProvider` + `ExternalId` from the instance-profile identity, cache eviction), `src/ctrl/byoc/CredentialCtrl.groovy` (verify-on-create, masking, trust-policy template, audit events), `src/model/json/ByocCredential.groovy` (credential model: ak/sk | assumeRoleArn/externalId).
