# Verification log — m0-secure-skeleton

**HEAD:** `4b9293b` · **Branch:** `feat/cloud-provider-vm-hosts` · **Date:** 2026-12-01 · **JDK:** OpenJDK 11 (`/usr/lib/jvm/java-11-openjdk-amd64`, target 1.8)

## Commands & Evidence

```bash
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -pl cloud-provider-adaptor test
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0 - NonceCacheTest
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 - CachedBodyRequestWrapperTest
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 - HmacSignerTest
Tests run: 12, Failures: 0, Errors: 0, Skipped: 0 - HmacAuthFilterTest
Tests run: 12, Failures: 0, Errors: 0, Skipped: 0 - StartupValidatorTest
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 - SecretFingerprintTest
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 - CredentialCipherTest
Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 - GlobalExceptionHandlerTest
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 - RequestIdFilterTest
Tests run: 47, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
exit 0
```

```bash
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package -q
# Full reactor (cachecloud-custom, cachecloud-web, cloud-provider-adaptor)
exit 0
```

```bash
$ unzip -p cloud-provider-adaptor/target/cloud-provider-adaptor.jar BOOT-INF/classes/application.yml | grep -E 'CPA_CREDENTIAL_ENCRYPT_KEY|CPA_CLIENT_CACHECLOUD_WEB_SECRET'
        secret-key: ${CPA_CLIENT_CACHECLOUD_WEB_SECRET:}
    encrypt-key: ${CPA_CREDENTIAL_ENCRYPT_KEY:}
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor dependency:tree | grep -i log4j || echo "no log4j found"
no log4j found
```

```bash
# Schema & Docker Compose DB (cpa-dev-mysql, cpa-dev-redis, cpa-devnet)
$ docker exec cpa-dev-mysql mysql -ucpa -pcpa -D cloud_provider_adaptor -e "SHOW TABLES;"
cloud_audit_log
cloud_credential
cloud_launch_setting
cloud_operation
cloud_subnet
cloud_vm
cloud_vpc
```

```bash
# Live boot checks (local profile against cpa-dev-mysql)
health={"status":"UP"}
swagger=200
unsigned=401  ({"success":false,"code":"UNAUTHORIZED","message":"missing headers",...})
traversal (--path-as-is /actuator/..;/v1/providers)=401  ({"success":false,"code":"UNAUTHORIZED","message":"missing headers",...})
signed (cpa-curl.sh GET /v1/providers)=404  (passed HMAC auth; controller added in M1.7)
replay (same CPA_NONCE)=401  ({"success":false,"code":"UNAUTHORIZED","message":"nonce reused",...})
missing CPA_CREDENTIAL_ENCRYPT_KEY → fail-fast IllegalStateException naming cpa.credential.encrypt-key
online + cpa.docker.enabled=true → fail-fast IllegalStateException naming cpa.docker.enabled
```

## Acceptance scenarios
| AC | Evidence | Result |
|---|---|---|
| AC-1 (FR-1) | `cloud-provider-adaptor.jar` executable; `${CPA_*}` placeholders intact; zero `log4j` in `dependency:tree` | ✅ |
| AC-2 (FR-2) | All 7 tables present in `cloud_provider_adaptor`; live boot `/actuator/health` → `{"status":"UP"}` | ✅ |
| AC-3 (FR-3) | `GlobalExceptionHandlerTest` (5/5), `RequestIdFilterTest` (2/2) | ✅ |
| AC-4 (FR-4) | `StartupValidatorTest` (12/12); live fail-fast on missing key & docker-on-online; `/v2/api-docs` HTTP 200 | ✅ |
| AC-5 (FR-5) | `CredentialCipherTest` (5/5), `SecretFingerprintTest` (2/2) | ✅ |
| AC-6 (FR-6) | `HmacSignerTest` (4/4), `NonceCacheTest` (3/3), `CachedBodyRequestWrapperTest` (2/2), `HmacAuthFilterTest` (12/12); live 401/404/replay/traversal checks | ✅ |
| AC-7 (FR-7) | `mvn -B package` green on JDK 11; `cloud-provider-adaptor/README.md` dependency baseline & `AGENTS.md` updated | ✅ |

## M0 Exit Checklist
- [x] Reactor build green (`mvn -B package` on JDK 11)
- [x] Module tests green (47/47)
- [x] Health UP (`:8889/actuator/health`)
- [x] 401/404 behaviour shown with `cpa-curl.sh` (plus replay 401 & traversal 401)
- [x] Schema applied (7 tables in `cloud_provider_adaptor`)
- [x] `AGENTS.md` updated
- [x] Agent 2 independent review completed and all Critical/Important findings fixed

## Notes / retrospective
- Live boot immediately caught two real issues unit tests alone missed: missing `@Autowired` on `VmRules`'s Spring constructor, and SnakeYAML 1.1 parsing unquoted `enforce-mode: off` as boolean `"false"`.
- Agent 2's independent security review caught Tomcat semicolon/path-traversal bypass (`/actuator/..;/v1/...`), `Math.abs(Long.MIN_VALUE)` timestamp overflow, and multi-profile `local,online` docker bypass.
