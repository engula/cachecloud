# Examples — a feature task and a bug fix, done the documented way

Transcripts below are **illustrative** (the module does not exist yet); commands, file names, vectors and code shapes are the real ones agents must produce. Fixed vectors come from `tdd-conventions.md` §3.

---

## Example 1 — feature task on the fast lane: `HmacSigner` (part of feature `hmac-auth`)

### 1.1 Brief (`feature-brief.md`)

```markdown
# Feature brief — hmac-auth

- **Request:** Callers must authenticate to the adaptor with an HMAC-SHA256 signature (plan §8.2, design §3.4).
- **Source:** plan phase 1 (`hmac-auth`), adaptor design §3.4 / §5.2
- **Size:** M   **Risk:** security-relevant: yes   **Autonomy:** L1
- **In scope:** `HmacSigner`, `NonceCache`, `CachedBodyRequestWrapper`, `HmacAuthFilter`, unit tests
- **Out of scope:** client-side copy in cachecloud-web (phase 10), TLS, IP allow-list UI
- **Approvals:** scope: maintainer 2026-12-02
```

`spec.md` has six FRs and ACs; card 01 is the signer. Fast-lane reviews are combined for S cards only — `hmac-auth` is M and security-relevant, so it gets the full two-stage review.

### 1.2 Task card (`task-card-01.md`)

```markdown
# Task card 01 — HmacSigner (string-to-sign, sign, verify, sha256Hex)

**Feature:** hmac-auth · **Depends on:** — · **Size:** 1 h · **Security-relevant:** yes

## Goal
Pure functions for request signing exactly as design §3.4/§5.2: stringToSign = METHOD\npath\ntimestamp\nnonce\nsha256hex(body);
signature = Base64(HMAC-SHA256(secret, stringToSign)); verify uses a constant-time comparison and returns false on malformed input.

## Files
- Create: `cloud-provider-adaptor/src/main/java/com/sohu/cache/cloud/security/HmacSigner.java`
- Tests: `cloud-provider-adaptor/src/test/java/com/sohu/cache/cloud/security/HmacSignerTest.java`

## RED — write the failing test(s) first
1. Tests: `signsGetWithEmptyBodyWithFixedVector`, `signsPostWithJsonBodyWithFixedVector`, `verifyRejectsTamperedBody`,
   `verifyReturnsFalseOnMalformedBase64`, `sha256OfEmptyBodyIsKnownConstant`.
2. Run: `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test -Dtest=HmacSignerTest`
3. Expected failure: first run does not compile (`HmacSigner` missing) → add a stub whose methods throw
   `UnsupportedOperationException("not implemented")` → run again → 5 tests fail with that exception. Only then GREEN.

## GREEN — minimal implementation
`final` class, private constructor, `Mac.getInstance("HmacSHA256")`, `Base64`, `MessageDigest.isEqual`; wrap the checked
exceptions in `IllegalStateException` with a Chinese message; no logging, no config, no dependencies.

## REFACTOR
Extract `hmac(secret, bytes)` if `sign` and `verify` both need it. Nothing else.

## Verify
- `mvn -q -pl cloud-provider-adaptor test -Dtest=HmacSignerTest` → `Tests run: 5, Failures: 0`
- `mvn -q -pl cloud-provider-adaptor test` → suite green · `mvn -B package` → BUILD SUCCESS

## Docs to update
- [ ] `security/package-readme.md`: HmacSigner row + the fixed vectors (so the cachecloud-web copy can be checked)
- [ ] `AGENTS.md`: none

## Constraints reminder
Java 8 only · Chinese messages · fixed vectors only (no real secrets) · no filtering changes.

## Commit
`add hmac signer with tests`
```

### 1.3 RED — the test

```java
package com.sohu.cache.cloud.security;

import org.junit.Test;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class HmacSignerTest {
    /** 与cachecloud-web中HmacSigner副本共用的固定向量, 禁止修改 */
    private static final String SECRET = "unit-test-secret-key";
    private static final String NONCE  = "11111111-1111-1111-1111-111111111111";
    private static final String TS     = "1730419200";

    @Test
    public void signsGetWithEmptyBodyWithFixedVector() {
        String s2s = HmacSigner.stringToSign("GET", "/v1/providers", TS, NONCE, new byte[0]);
        assertEquals("KchSw5A6YhLqoyuYfjOFn/5xfVDv9PUDy6WJQqeST2Y=", HmacSigner.sign(SECRET, s2s));
    }

    @Test
    public void signsPostWithJsonBodyWithFixedVector() {
        byte[] body = "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        String s2s = HmacSigner.stringToSign("POST", "/v1/credentials", TS, NONCE, body);
        assertEquals("LpEOP9kXKAGd3C1/CH02fMXv2nMJnu00jSGzpC40C2U=", HmacSigner.sign(SECRET, s2s));
    }

    @Test
    public void verifyRejectsTamperedBody() {
        byte[] body = "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        String signature = HmacSigner.sign(SECRET, HmacSigner.stringToSign("POST", "/v1/credentials", TS, NONCE, body));
        String tampered = HmacSigner.stringToSign("POST", "/v1/credentials", TS, NONCE, "{\"name\":\"y\"}".getBytes(StandardCharsets.UTF_8));
        assertFalse(HmacSigner.verify(SECRET, signature, tampered));
        assertTrue(HmacSigner.verify(SECRET, signature, HmacSigner.stringToSign("POST", "/v1/credentials", TS, NONCE, body)));
    }

    @Test
    public void verifyReturnsFalseOnMalformedBase64() {
        assertFalse(HmacSigner.verify(SECRET, "not*base64*", "GET\n/v1/providers\n1\nn\nx"));
    }

    @Test
    public void sha256OfEmptyBodyIsKnownConstant() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", HmacSigner.sha256Hex(new byte[0]));
    }
}
```

RED evidence as it must appear in `impl-report-01.md` (illustrative):

```
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test -Dtest=HmacSignerTest
[ERROR] .../HmacSignerTest.java:[15,24] cannot find symbol: class HmacSigner        exit 1
→ stub added (methods throw UnsupportedOperationException("not implemented"))
$ ... -Dtest=HmacSignerTest
Tests run: 5, Failures: 0, Errors: 5 … java.lang.UnsupportedOperationException: not implemented   exit 1
```

### 1.4 GREEN — the implementation

```java
package com.sohu.cache.cloud.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * HMAC-SHA256请求签名工具(纯函数, 无状态)
 * 签名串: METHOD\npath\ntimestamp\nnonce\nsha256hex(body); 签名: Base64(HMAC-SHA256(secret, 签名串))
 */
public final class HmacSigner {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String SHA_256 = "SHA-256";

    private HmacSigner() {
    }

    public static String stringToSign(String method, String path, String timestamp, String nonce, byte[] body) {
        return method + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + sha256Hex(body == null ? new byte[0] : body);
    }

    public static String sign(String secretKey, String stringToSign) {
        return Base64.getEncoder().encodeToString(hmac(secretKey, stringToSign.getBytes(StandardCharsets.UTF_8)));
    }

    /** 常量时间比较; 签名格式非法时返回false而不是抛异常 */
    public static boolean verify(String secretKey, String expectedSignature, String stringToSign) {
        byte[] expected;
        try {
            expected = Base64.getDecoder().decode(expectedSignature == null ? "" : expectedSignature);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(expected, hmac(secretKey, stringToSign.getBytes(StandardCharsets.UTF_8)));
    }

    public static String sha256Hex(byte[] body) {
        try {
            byte[] digest = MessageDigest.getInstance(SHA_256).digest(body == null ? new byte[0] : body);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前JDK不支持SHA-256", e);
        }
    }

    private static byte[] hmac(String secretKey, byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return mac.doFinal(data);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HMAC签名计算失败", e);
        }
    }
}
```

GREEN evidence (illustrative): `Tests run: 5, Failures: 0, Errors: 0` · suite `Tests run: 12, Failures: 0` · `BUILD SUCCESS`.

### 1.5 Spec review (`spec-review-01.md`) and quality review (`code-review-01.md`)

```markdown
SPEC: ✅ compliant — all four functions present; vector constants match tdd-conventions §3; no extras
(extra: `body == null` handling is not in the card → accepted as the minimal way to honor "empty body → sha256 of empty input")
```

```markdown
### Strengths — constant-time compare on raw MAC bytes (HmacSigner.java:38); malformed input → false, no exception
### Issues — Critical: none · Important: none · Minor: `stringToSign` with null body: document in Javadoc (fixed in re-review)
### Assessment — Ready: Yes
Checklists: project ☑ security ☑ (no secret in messages; verify constant-time) tests ☑ docs ☑ (security/package-readme.md updated)
```

---

## Example 2 — bug fix: "second client gets `nonce reused`" (`fix-nonce-cache-key`)

### 2.1 Bug report (`bug-report.md`)

```markdown
# Bug report — fix-nonce-cache-key

- **Severity:** S2 · **Route:** full · **Autonomy:** L1
- **Environment:** local, mock provider, commit 3f2c1ab; clients `cachecloud-web` and `ops`
- **Symptom:** the integration test script signs one request per client with the same fixed nonce
  (`script/cpa-curl.sh` with `CPA_NONCE` pinned) → the second client receives
  `401 {"code":"UNAUTHORIZED","message":"nonce reused"}`.
- **Expected:** nonces are unique per client; a nonce used by client A must not invalidate the same value from client B (plan §8.2: "nonce cache keyed by accessKey + ':' + nonce").
- **Steps:** 1) `CPA_AK=cachecloud-web CPA_SK=a CPA_NONCE=1111… bash cpa-curl.sh GET /v1/providers` → 200
            2) `CPA_AK=ops CPA_SK=b CPA_NONCE=1111… bash cpa-curl.sh GET /v1/providers` → 401 nonce reused
- **Evidence:** requestId 7c1e…, log line `HmacAuthFilter: nonce reused client=ops`.
- **Impact:** scripts/tests with fixed nonces collide across clients; real UUIDs make it rare, but the cache also lets
  one client evict another's nonce slot → replay protection semantics are wrong.
```

### 2.2 Reproduction + evidence (B1) and root cause (B2) → `rca.md` (excerpt)

```markdown
## Reproduction
Unit-level: two requests through HmacAuthFilter with different access keys and the same nonce → second gets 401.
Reproduced 3/3 on 3f2c1ab.

## Evidence
- Boundary instrumentation (temporary log in HmacAuthFilter before/after nonceCache.putIfAbsent):
  req1 key=cachecloud-web nonce=1111… → putIfAbsent=true ; req2 key=ops nonce=1111… → putIfAbsent=false
- git log -3 -- security/NonceCache.java: keying introduced in "add nonce cache" (unchanged since).
- Working sibling: the design (§8.2) says key = accessKey + ":" + nonce; the implementation uses nonce only.

## Hypothesis
NonceCache keys the Guava cache by nonce only → confirmed by changing the key to accessKey + ":" + nonce in a scratch patch (both requests then pass). Patch reverted before the real fix.

## Root cause
NonceCache.putIfAbsent(nonce) ignores the client identity; the filter calls it with the nonce only. The design's per-client key was lost between plan §8.2 and the card.

## Why it was not caught
No test used two clients; the card for NonceCache listed only "second use rejected" and "expiry".

## Proposed fix
One change: NonceCache.putIfAbsent(accessKey, nonce) keys by accessKey + ":" + nonce; HmacAuthFilter passes `key.getAccessKey()`.

## Regression test
HmacAuthFilterTest#acceptsSameNonceFromDifferentClients — would have failed before the fix (second request 401).

## Same pattern elsewhere?
Request-id filter: not security relevant. No other caches keyed by untrusted input alone. None.
RCA review: 2026-12-03 Agent 2 (RCA): ✅
```

### 2.3 Regression test RED (B3)

```java
@Test
public void acceptsSameNonceFromDifferentClients() throws Exception {
    SignatureHeaders first  = signed("GET", "/v1/providers", client("cachecloud-web", "unit-test-secret-key"), NONCE, TS);
    SignatureHeaders second = signed("GET", "/v1/providers", client("ops", "another-unit-test-secret"), NONCE, TS);
    filter.doFilter(request(first), response(), chain());      // passes the filter
    filter.doFilter(request(second), response(), chain());     // before the fix: 401 "nonce reused"
    verify(chainServlet, times(2)).service(any(), any());
}
```

RED evidence (illustrative): `Tests run: 1, Failures: 1 — Wanted 2 times but was 1 time … (second response status 401)`.

### 2.4 Fix GREEN + revert-check (B4)

```java
// NonceCache.java — before
public boolean putIfAbsent(String nonce) {
    return cache.asMap().putIfAbsent(nonce, Boolean.TRUE) == null;
}
// NonceCache.java — after (one change)
/** 按客户端隔离nonce, 避免不同调用方互相占用同一个nonce */
public boolean putIfAbsent(String accessKey, String nonce) {
    return cache.asMap().putIfAbsent(accessKey + ":" + nonce, Boolean.TRUE) == null;
}
// HmacAuthFilter.java — the only caller
if (!nonceCache.putIfAbsent(clientKey.getAccessKey(), nonce)) { … "nonce reused" }
```

Revert-check recorded in the report: `git stash` (fix removed) → regression test fails again → `git stash pop` → passes; suite green; `BUILD SUCCESS`. Docs: plan §8.2 unchanged (already correct), `security/package-readme.md` gained the per-client note, plan risk row added ("nonces must be keyed per client").

### 2.5 Review + close (B5/B6)

Spec review: fixes exactly the RCA cause; no extras. Quality review: Important → "add the boundary test `expiresAfterWindow` with a fake `Ticker` so the per-client entries are also shown to expire" (fixed in the loop). Verification log: regression test + original script reproduction (both clients 200). Status closed.

---

## Example 3 — a `cachecloud-web` phase-10 card with a manual verification script (option B)

Run this card against the adaptor in **docker mode** (`local` profile): the "VM" is a container at `172.28.0.11` with SSH user `cachecloud-open`, so `register`, the SSH check and the Redis deployment are real. Against the in-memory mock the same script stops at step 4 by design (`192.0.2.x` is not routable) — that is the expected API-shape-only outcome, not a bug.

```markdown
# Task card 03 — CloudVmService.registerToHostPool guards (cachecloud-web)

**Feature:** cloud-vm-service · **Size:** 2 h · **Security-relevant:** no (no secrets; HMAC secret stays in the client)

## Goal
Implement design (integration) §4.4 `registerToHostPool`: RUNNING + privateIp check, IP-conflict check against an
online machine of another vmId, SSH login check (`ls / | wc -l`), room creation, `machineDeployCenter.addMachine`,
write-back REGISTERED.

## Files
- Create: `cachecloud-web/src/main/java/com/sohu/cache/web/service/impl/CloudVmServiceImpl.java` (method), `web/vo/cloud/*`
- Modify: `spring/spring-mvc.xml` (interceptor mapping `/manage/cloudVm/*`, `/manage/cloudVm/**`)

## RED
- If tests enabled (§9 option A): `CloudVmServiceImplTest#rejectsIpAlreadyOnlineForAnotherVm` etc. with mocked
  `MachineCenter`/`MachineDeployCenter`/`CloudProviderAdaptorClient`.
- Otherwise (option B) the RED/GREEN evidence is this script, run **before** the implementation (expect failures) and after:
```bash
# mock provider running on :8081, cachecloud-web on :8080, logged-in cookie in COOKIE
curl -s -b "$COOKIE" -X POST 'http://127.0.0.1:8080/manage/cloudVm/register?vmId=1&useType=0'   # before: 404 (no endpoint)
mysql -e "select ip, room, mem, cpu, disk, available, extra_desc from cachecloud_open.machine_info where ip='192.0.2.11'"
mysql -e "select name, operator, ip_network from cachecloud_open.machine_room where name in ('cn-hangzhou-i', 'docker-devnet-1')"
CPA_AK=cachecloud-web CPA_SK=dev bash cloud-provider-adaptor/script/cpa-curl.sh GET /v1/vms/1     # expect hostPoolStatus REGISTERED
# negative: register again with vmId=2 pointing to the same ip → expect error "IP已被其他机器占用"
```

## Docs to update
- [ ] `web/service/package-readme.md`, `web/controller/package-readme.md`, `AGENTS.md` (new endpoints + config block)
```
