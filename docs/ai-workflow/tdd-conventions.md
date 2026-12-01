# TDD Conventions — tests in `cloud-provider-adaptor` (and the phase-10 code)

Project-specific rules on top of the generic RED → GREEN → REFACTOR discipline. The "why" of TDD is in the `test-driven-development` skill; this document is the *how* here. Rules that apply everywhere: [`constitution.md`](constitution.md) §B.

## 1. Tooling and commands

| Item | Value |
|---|---|
| Framework | JUnit 4.13.1 (`junit:junit`, version managed by the root pom) |
| Mocking / assertions | Mockito + AssertJ + Hamcrest as managed by the Spring Boot 2.2.9 BOM through `spring-boot-starter-test` (test scope); spring-test for `MockMvc`, `MockHttpServletRequest` |
| Runner | Maven Surefire **2.22.2** pinned in `cloud-provider-adaptor/pom.xml` (overrides root's 2.16), **`<skipTests>false</skipTests>` set only in `cloud-provider-adaptor/pom.xml`** |
| JDK for local runs | 11 (`JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64`); CI compiles on 1.8 — never use APIs newer than Java 8 |
| Encoding / timezone | surefire `argLine`: `-Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai` (same as production); tests still use explicit `Instant`/`ZoneId` |

```bash
# whole module suite (the "suite green" command used in every report)
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test

# one class / one method (the RED/GREEN command used in task cards)
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test -Dtest=HmacSignerTest
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test -Dtest='HmacSignerTest#rejectsNonceReusedWithinWindow'

# whole reactor, CI parity (cachecloud-custom must be installed once: mvn install at the root)
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package

# local manual verification against the mock provider (API shape only)
CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) CPA_CLIENT_CACHECLOUD_WEB_SECRET=dev \
CPA_BOOTSTRAP_SSH_PASSWORD=dev java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar --cpa.mock.enabled=true

# local end-to-end verification in docker mode (real containers as VMs; Linux host) — integration design §12.1
docker build -t cpa-dev-vm:ubuntu-22.04 cloud-provider-adaptor/docker/dev-vm
docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d
CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) CPA_CLIENT_CACHECLOUD_WEB_SECRET=dev \
CPA_BOOTSTRAP_SSH_PASSWORD=cachecloud-open java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar --spring.profiles.active=local
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh GET /v1/local/status   # image + network + CLI version
```

Test sources: `cloud-provider-adaptor/src/test/java/com/sohu/cache/cloud/<package>/<ClassUnderTest>Test.java`. No `src/test/resources` except fixed fixtures.

## 2. Naming and shape

- Class: `<ClassUnderTest>Test`; for a behavior spanning classes `<Feature>Test` (e.g. `HostPoolGuardTest`).
- Method: a behavior sentence in `should`/`rejects`/`maps`/`returns` form — `rejectsNonceReusedWithinWindow`, `mapsPendingToStartingWhenActionIsStart`, `returnsMaskedAccessKeyId`. "and" in a name → split the test.
- One behavior per test; arrange–act–assert with blank lines between; no logic in tests (no loops except in parameterized tests).
- Parameterized tests (`@RunWith(Parameterized.class)`) for mapping tables (status mappers, validation matrix, masking).
- Test data: constants at the top of the test or a tiny `*Fixtures` class per package; never shared mutable state.

## 3. Fixed vectors (the only "secrets" allowed anywhere)

| Purpose | Value |
|---|---|
| HMAC client secret (unit tests, both modules) | `unit-test-secret-key` |
| Nonce | `11111111-1111-1111-1111-111111111111` |
| Timestamp | `1730419200` = `2024-11-01T00:00:00Z` → `Clock.fixed(Instant.ofEpochSecond(1730419200L), ZoneOffset.UTC)` |
| SHA-256 of empty body | `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855` |
| `GET /v1/providers`, empty body → signature | `KchSw5A6YhLqoyuYfjOFn/5xfVDv9PUDy6WJQqeST2Y=` |
| `POST /v1/credentials`, body `{"name":"x"}` (sha256 `0229d37e33daae149bf40543a5ce1db4459d10f830d5139279aa2bfd5f6485a1`) → signature | `LpEOP9kXKAGd3C1/CH02fMXv2nMJnu00jSGzpC40C2U=` |
| AES-256-GCM test key (Base64 of bytes 0x00–0x1f) | `AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=` |
| Test access key / name | `cachecloud-web` / `unit-test-client` |
| Sample ARNs | `arn:aws:iam::112233445566:role/cachecloud-provider`, `acs:ram::1234567890:role/cachecloud-provider` |
| Fake instance ids / ips | `i-00000000000000001`, `i-bp1mock`, `192.0.2.11` |

The HMAC vectors are computed with `stringToSign = METHOD "\n" path "\n" timestamp "\n" nonce "\n" sha256hex(body)` and `Base64(HMAC-SHA256(secret, stringToSign))`; the same constants go into the Javadoc of both `HmacSigner` copies (adaptor and `cachecloud-web`) so they cannot drift.

## 4. Mocking boundaries

| Boundary | Use | Rule |
|---|---|---|
| `CloudProvider` SPI | Mockito mock for single-call services; a hand-written `FakeCloudProvider` for poller/flow tests | the fake is stateful (advance statuses per `listInstances` call), the mock is for one-shot verifications |
| `DockerEngine` (docker provider) | `FakeDockerEngine` — an in-memory table of containers (name → labels, ip, state) with the same interface as `DockerCliEngine` | unit tests never invoke the `docker` CLI; `DockerCliEngine` itself is tested by parsing **recorded JSON fixtures** (`docker inspect`/`ps` output saved under `src/test/resources/docker/`), and once per feature by the manual docker loop |
| `DockerModelMapper` input | recorded JSON fixtures | no string-built fake JSON — use real `docker inspect --format '{{json .}}'` captures |
| `*Dao` | Mockito mocks | services never touch a DB in unit tests; mapper SQL is verified by the manual script |
| SDK clients (`Ec2Client`, `StsClient`, Aliyun `Client`) | Mockito mocks of the client type, created by a mocked `*ClientFactory` | tests never construct real clients that could open connections; `StsAssumeRoleCredentialsProvider` is built with a mock `StsClient` |
| `CredentialCipher` | the real `AesGcmCredentialCipher` with the test key | cheap and real — do not mock crypto |
| `Clock` | `Clock.fixed(...)` injected | every time comparison (expiry, timeout, clock skew) is tested at the boundary (`== now`, `== now ± 1 s`) |
| Randomness (`externalId` generation, IV is fine) | inject `Supplier<String>` / a seedable generator | tests never assert on random output |
| HTTP layer | `MockMvc` standalone (`standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler())`), `MockHttpServletRequest`/`MockFilterChain` for filters | no embedded container, no ports |

Never mock: the class under test, value objects, enums, `Clock` (use fixed real), `CredentialCipher` (use real with test key), `ApiResponse`.

## 5. Patterns

**Pure logic — real code, table-driven**
```java
public class AwsModelMapperTest {
    private final AwsModelMapper mapper = new AwsModelMapper();

    @Test
    public void mapsPendingToStartingWhenActionIsStart() {
        assertThat(mapper.toVmStatus("pending", OperationAction.START_VM)).isEqualTo(VmStatus.STARTING);
    }

    @Test
    public void mapsPendingToPendingWhenActionIsCreate() {
        assertThat(mapper.toVmStatus("pending", OperationAction.CREATE_VM)).isEqualTo(VmStatus.PENDING);
    }
}
```

**Service with mocked boundaries — assert on the service, verify the boundary only as a guard**
```java
@RunWith(MockitoJUnitRunner.class)
public class CredentialServiceTest {
    @Mock CloudCredentialDao credentialDao;
    @Mock CloudProviderRegistry registry;
    @Mock CloudProvider provider;
    @Mock CloudAuditLogDao auditLogDao;
    @InjectMocks CredentialService service;      // cipher + Clock set in @Before

    @Test
    public void rejectsDuplicateAccessKeyWithConflict() {
        when(credentialDao.selectByFingerprint("aws", FINGERPRINT)).thenReturn(existingRow());
        assertThatThrownBy(() -> service.create(akSkRequest(), client()))
            .isInstanceOf(CpaException.class)
            .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
        verify(provider, never()).verifyCredential(any());
    }
}
```

**Time-dependent logic — fixed clock at the boundary**
```java
service.setClock(Clock.fixed(Instant.ofEpochSecond(1730419200L), ZoneOffset.UTC));
request.setTokenExpiration(new Date(1730419200L * 1000));   // == now
assertThatThrownBy(() -> service.loadDto(1L)).matches(e -> code(e) == ErrorCode.CREDENTIAL_EXPIRED);
```

**Poller — fake provider + fake clock, no scheduler, no sleeps**
```java
@Test
public void createVmSucceedsOnlyAfterRunningAndSshProbe() {
    when(operationDao.selectRunning(50)).thenReturn(singletonList(runningCreateOp()));
    fakeProvider.advanceTo(VmStatus.RUNNING);                       // one listInstances call
    when(sshProbe.isOpen("192.0.2.11", 22, 3000)).thenReturn(false);
    poller.pollOnce();
    assertThat(statusOf(op())).isEqualTo("RUNNING");               // not done without ssh
    when(sshProbe.isOpen("192.0.2.11", 22, 3000)).thenReturn(true);
    poller.pollOnce();
    assertThat(statusOf(op())).isEqualTo("SUCCESS");
    verify(fakeProvider, times(2)).listInstances(any(), anyString(), any());   // one call per tick, not per vm
}
```

**Filter**
```java
MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/providers");
req.addHeader("X-CPA-Access-Key", "cachecloud-web");
// ... timestamp/nonce/signature headers
MockHttpServletResponse res = new MockHttpServletResponse();
filter.doFilter(req, res, new MockFilterChain());
assertThat(res.getStatus()).isEqualTo(401);
assertThat(res.getContentAsString()).contains("UNAUTHORIZED");
```

**Controller (envelope + status code + validation)**
```java
mockMvc = standaloneSetup(new CredentialController(service)).setControllerAdvice(new GlobalExceptionHandler()).build();
mockMvc.perform(post("/v1/credentials").contentType(APPLICATION_JSON).content("{\"name\":\"\"}"))
       .andExpect(status().isBadRequest())
       .andExpect(jsonPath("$.code").value("INVALID_PARAM"))
       .andExpect(jsonPath("$.requestId").exists());
```

**Client factory — provider type per auth type, no network**
```java
AwsCredentialsProvider p = factory.provider(credential(STS_TOKEN));
assertThat(p.resolveCredentials()).isInstanceOf(AwsSessionCredentials.class);
verifyNoInteractions(stsClientMock);     // ASSUME_ROLE only: built with the mock StsClient, never resolved here
```

## 6. Determinism rules

- No `Thread.sleep`, no `awaitility`, no scheduler in tests; call the method (`pollOnce()`, `filter.doFilter`, controller method).
- No network: no real SDK clients, no `RestTemplate` to real hosts; the mock provider is the only "cloud".
- No database, no Redis, no Spring Boot context unless a slice is unavoidable (then `@SpringBootTest(classes = …)` with a minimal configuration and no datasource).
- No randomness in asserted output.
- Order-independent: tests never depend on other tests or on execution order.

## 7. Evidence format (what goes into `impl-report-NN.md`)

```
### RED
$ JAVA_HOME=… mvn -q -pl cloud-provider-adaptor test -Dtest='CredentialServiceTest#rejectsDuplicateAccessKeyWithConflict'
Tests run: 1, Failures: 1 …
Expected: CpaException with code CONFLICT — but nothing was thrown (fingerprint lookup never called)
exit 1

### GREEN
$ JAVA_HOME=… mvn -q -pl cloud-provider-adaptor test -Dtest='CredentialServiceTest#rejectsDuplicateAccessKeyWithConflict'
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0   exit 0
$ JAVA_HOME=… mvn -q -pl cloud-provider-adaptor test
Tests run: 87, Failures: 0, Errors: 0, Skipped: 0   exit 0
$ JAVA_HOME=… mvn -B package
BUILD SUCCESS   exit 0
```
A RED entry without the failing assertion text is not evidence; a GREEN entry without the whole-suite line is not evidence.

## 8. Test catalog (reviewer checks against this list)

| Package / class | Must have |
|---|---|
| `common.GlobalExceptionHandler` | validation → 400 + field list; `CpaException` → its code; `ProviderException` → 422 payload; `Exception` → 500 + requestId |
| `security.HmacSigner` | both fixed vectors; tampered body/path/method; empty body hash |
| `security.NonceCache` | second use rejected; per-client keying (same nonce from another client accepted); expiry after window (fake clock / injectable ticker) |
| `security.HmacAuthFilter` | missing headers, unknown key, expired timestamp (± window boundary), reused nonce, bad signature, bypass list (actuator/swagger), CIDR allow-list, `cpa.client` attribute set |
| `security.CachedBodyRequestWrapper` | body readable twice (stream + reader), 1 MiB cap |
| `crypto.AesGcmCredentialCipher` | round trip; same plaintext → different ciphertext (IV); wrong key → `CpaException`; bad prefix; unicode plaintext |
| `crypto.SecretFingerprint` | stable per `(provider, authType, discriminator)` (`accessKeyId` for `AK_SK`/`STS_TOKEN`, `roleArn` for `ASSUME_ROLE` — two roles sharing one base AK produce distinct fingerprints, `"runtime"` for `RUNTIME_IDENTITY`); changes with each input; not reversible by inspection |
| `provider.model` mappers (`AwsModelMapper`, `AliyunModelMapper`) | every row of the status table with and without action context; null/unknown → `UNKNOWN`; memory MB→GB rounding |
| `provider.CloudProviderRegistry` | lookup by code; unknown → 400 |
| `provider.CredentialClientRegistry` | cache hit returns same instance; key changes on any secret field change; `evict` closes `AutoCloseable` providers |
| `provider.CloudInitUserData` | placeholders replaced; no `{{` left; password mode keeps `chpasswd`, drops `ssh_authorized_keys`; keypair mode the reverse; Base64 round trip |
| `provider.MetadataService` | cache hit avoids provider call; TTL expiry (clock); `invalidate(credentialId)` |
| `credential.CredentialService` | validation matrix (parameterized: required/forbidden per auth type, ARN formats, `tokenExpiration` in the past), masking rules, duplicate → 409, delete guard → 409, `null` secret keeps old ciphertext, verify-on-create persists nothing on failure, `loadDto` expiry (`== now`, `now + warn − 1`, `now + warn`), `reset` evicts caches, audit row per action |
| `network.NetworkService` | sync upsert rules (`managed` kept for known, 0 for adopted); delete of `managed=0` → 409; create/delete go through `OperationService` |
| `operation.OperationService` | running op on same resource → 409; `REBOOT_VM` → `SUCCESS` immediately; sync-part `ProviderException` → `FAILED` + 422 |
| `operation.OperationPoller` | single & batch `CREATE_VM` (via `create_operation_id`) need **every** VM `RUNNING` **and** ssh probe; probe disabled → `RUNNING` is enough; `START/STOP/DELETE` targets; gone-on-delete → `SUCCESS`; timeout from `create_time` → `FAILED(TIMEOUT)`; expired `STS_TOKEN` → `FAILED(CREDENTIAL_EXPIRED)` with zero provider calls; one `listInstances` per (credential, region) group per tick; throttling → skip tick |
| `vm.VmService` | `count` 0/11 → 400; non-`PostPaid` → 400; subnet ∉ vpc → 400; expiring credential → 409; `REGISTERED` delete without force → 409, with force → 202; sync marks `TERMINATING` rows `TERMINATED`, others `UNKNOWN`; host-pool write-back |
| `vm.SshProbe` | open/closed/timeout (local `ServerSocket` on port 0 — the only allowed socket) ; mock provider short-circuit |
| `provider.docker.DockerModelMapper` | recorded `inspect`/`ps` fixtures → models; every `State.Status` → `VmStatus`; static IP, labels, created time |
| `provider.docker.IpAllocator` | lowest free address; skips used; exhausted → `ProviderError`; never returns the gateway `.1` |
| `provider.docker.DockerBootstrap` | env per ssh mode; command argument vectors built from validated names/labels only; missing image → `PROVIDER_ERROR` with the build hint |
| `provider.docker.DockerCloudProvider` (with `FakeDockerEngine`) | `runInstances` = one container per count with labels, static IP, `--cpus/--memory`; `stop/start/reboot/delete` mapping; `listInstances` filters `cpa.managed=true`; `ensureNetwork` once; `StartupValidator` refuses docker mode on non-local profiles |
| `operation.OperationWaitRegistry` / `OperationController` (long poll) | waiter woken on completion; completion-before-registration answered immediately; timeout → 200 `RUNNING`; `waitFor=all` vs `any`; `waitSeconds` > max → 400 (MockMvc `asyncDispatch`) |
| `provider.InstanceSpecSelector` (ported matrix) | requested eligible → chosen; unknown → error naming the type; below floor → message with both numbers; arm64 refused unless allowed; family outside `allowedFamilies` → `FAMILY_NOT_ALLOWED`; fallback chain (`request → roleScope setting → DEFAULT setting → YAML → first eligible` cheapest by cpu, memory, name); empty catalog; nothing eligible |
| `provider.LaunchRequestValidator` / `vm.LaunchSettingService` | every problem in one list (unknown type + unknown image + bad disk → 3); image by id *and* name; arch mismatch; `allowedFamilies` guard; zone not in region; per-zone subnet mismatch (`subnet.zoneId != slot.zoneId`); `STRICT_ROLE_ZONE` rejects replica zone overlapping primary zone; disk 10/2048 boundaries; `LaunchSettingService.save` validates against live catalog and persists nothing on 400, upserts valid `DEFAULT`/`DATA`/`SENTINEL` rows + audit |
| `provider.PriceTable` / `InstanceCatalogService` / `ZonePlanner` | malformed entries ignored; unknown → null; monthly = hourly × 730 · availability filter, eligibility reasons, ordering, cache hit · `ZonePlan` primary/replica interleaving & 1-to-1 subnet pairing (`PRIMARY` → `primaryZoneId`/`primarySubnetId`, `REPLICA_r` → `replicaZoneIds[r]`/`replicaSubnetIds[r]`), `zoneSubnets` round-robin fallback |
| `vm.NetworkGuard` (pure decision logic; inject `HomeNetwork` + `InstanceMetadataDetector` mock) | `off` skips; `warn` warns without refusing; `strict` passes home VPC and each allowed VPC, refuses foreign VPC (`VPC_MISMATCH` with both ids), refuses right VPC in wrong region, refuses `createVpc`, allows `createSubnet` in home VPC; missing home in strict → startup failure |
| `vm.SshKeyPairService` (mocked `CloudProvider`) | absent → `ensureSshKeyPair` called once, cached per (credential, region); same fingerprint → reuse, no call; taken name with different fingerprint → `cachecloud-web-<fp8>`, never overwrite/delete; `import-key-pair=false` → no provider call; log statements contain only the fingerprint (list-appender) |
| `provider.CloudInitUserData` (keypair part) | `authorized_keys` of the **bootstrap user** gets exactly `CPA_SSH_PUBLIC_KEY`; never written to `root`/`ec2-user`; password mode omits the block |
| `vm.InstanceMetadataDetector` | parses **recorded** Alibaba Cloud (`100.100.100.200`) / AWS IMDSv2 metadata fixtures under `src/test/resources/metadata/`; timeout → empty (fake HTTP never used); `docker`/`mock` → empty; declared-vs-detected verdicts (match / mismatch / no-metadata → warn only) |
| controllers | one `MockMvc` test per endpoint: status code, envelope, 202 for async endpoints |
| `cachecloud-web` phase 10 (if tests are enabled — §9) | `HmacSigner` vectors; room naming per `roomLevel` (≤ 20 chars); `MachineInfo` mapping (incl. `rack` = `zoneId`, `extra_desc` `role=`); `CloudZonePlacementPlanner` (primary/replica zone affinity, cross-AZ anti-affinity, `STRICT_ROLE_ZONE` shortfalls vs `PREFER_ZONE_SPREAD` warnings, sentinel spread); `registerToHostPool` guards (IP conflict, SSH fail, write-back); task step resume keys |

## 9. `cachecloud-web` (phase 10) — testing decision needed

`cachecloud-web` has no test suite and the root pom sets `skipTests=true` (see `AGENTS.md`). The integration code (client, service, task jobs, controller) is pure orchestration over mocked boundaries and is cheap to unit-test. Two options — the maintainer decides in F0 of the phase-10 feature:

| Option | What changes | Pros / cons |
|---|---|---|
| **A — tests for the new code only (recommended)** | add `cachecloud-web/src/test/java/com/sohu/cache/...` for the new classes; in `cachecloud-web/pom.xml` configure surefire `skipTests=false` with `<includes>` limited to the new test packages (`**/cloud/**/*Test.java`, `**/web/util/HmacSignerTest.java`) | same TDD rules as the adaptor; the rest of the module stays test-less; `AGENTS.md` gets one new fact |
| **B — manual verification only** | no test infrastructure; every phase-10 task card carries a curl + SQL script that the implementer runs and pastes | keeps the repo convention; slower feedback, no regression protection for the task jobs |

Until decided, phase-10 cards are written for option A but mark each test step "if tests enabled; otherwise script". Task classes extend `BaseTask` (many `@Autowired` collaborators): in tests, instantiate the prototype bean and set only the needed protected fields with `ReflectionTestUtils`; call step methods directly with a prepared `paramMap`.

## 10. Coverage and review expectations

- No numeric coverage gate. Instead: every public method of `common`, `security`, `crypto`, `provider.model`/mappers, `CredentialService`, `OperationService`, `OperationPoller`, `VmService`, `NetworkService` has at least one test per validation rule / guard / branch listed in §8.
- Every acceptance scenario in `spec.md` maps to a test (unit or `MockMvc`) or to a manual script step — the verifier checks this one-to-one.
- Flaky tests: zero tolerance — a test that fails intermittently is a defect of the test or the code; fix before proceeding; no retries, no `@Ignore` without a follow-up card.
- Tests are code: Chinese messages are allowed in assertions where they verify user-facing text; identifiers stay English; tests get the same review as production code.
