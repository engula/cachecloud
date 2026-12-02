# Review — m0-secure-skeleton (Agent 2 Round 1 + Fixes)

**Range:** `7f19167..63796ef` · **Agent:** Agent 2 (fresh `research` subagent) · **Date:** 2026-12-01

## Round 1 findings (all fixed)
1. **Critical** — `HmacAuthFilter.java:69,140-153`: `isBypassPath` prefix checks on raw `getRequestURI()` allowed `/actuator/..;/v1/providers` to bypass HMAC/CIDR under Tomcat 9.
   - **Fixed**: Reject `..`, `;`, `\`, `%2e`, `%2f`, `%3b`, `%5c` (case-insensitive) in `isSafeBypassTarget` and check both `requestURI` and `servletPath`; added `HmacAuthFilterTest#doesNotBypassPathTraversalOrSemicolonDisguisedUrls` (RED → GREEN).
2. **Important** — `HmacAuthFilter.java:118-122`: `Math.abs(nowSeconds - timestamp)` signed `long` overflow when `timestamp == nowSeconds - Long.MIN_VALUE`.
   - **Fixed**: Replaced with overflow-safe `timestamp < nowSeconds - skew || timestamp > nowSeconds + skew`; added test (RED → GREEN).
3. **Important** — `StartupValidator.java:110-130`: `local,online` multi-profile activation allowed `cpa.docker.enabled=true`.
   - **Fixed**: Require every active profile to start with `local`; added `StartupValidatorTest#refusesDockerModeWhenLocalAndOnlineProfilesCoexist` (RED → GREEN).
4. **Important** — `logback-spring.xml:8`: `<springProfile name="local">` left `local-*` without a root appender.
   - **Fixed**: Changed to `<springProfile name="!test &amp; !online">`.
5. **Important** — Unit test coverage gaps (`ClientKey`/`CpaProperties` masking, invalid Base64, blank client secret, duplicate access key, missing AWS regions, future/non-numeric timestamps).
   - **Fixed**: Added tests in `StartupValidatorTest` and `HmacAuthFilterTest` (total 47 unit tests, 0 failures).
6. **Important** — Stale `status.md` / `design-delta.md` and `/csrf` alignment in `spec.md`.
   - **Fixed**: Updated all workflow docs.
7. **Minor** — Deferred `CachedBodyRequestWrapper` instantiation until after `nonceCache.putIfAbsent`, rejected malformed CIDR with >1 `/`, wrapped `IllegalArgumentException` in `SecretFingerprint.buildKey`, and overrode `read(byte[], int, int)` in `CachedBodyRequestWrapper`.

## Round 2 delta re-review (`63796ef..4b9293b`)
- **Agent:** Agent 2 (fresh `research` subagent) · **Date:** 2026-12-01
- Verified all 7 Round-1 items fixed with zero regressions and 47/47 unit tests passing.
- **SPEC:** ✅ compliant · **Ready:** Yes
