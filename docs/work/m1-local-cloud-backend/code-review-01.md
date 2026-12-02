# Review — m1-local-cloud-backend (Agent 2 Round 1 + Fixes)

**Range:** `18caad8..cbc65ad` · **Agent:** Agent 2 (fresh `research` subagent) · **Date:** 2026-12-01

## Round 1 findings (all fixed)
1. **Critical** — `DockerCloudProvider.java:301-321`: `startInstance`/`stopInstance`/`rebootInstance`/`deleteInstance` did not verify `cpa.managed=true` before mutating containers; `runInstances` clientToken lookup also did not verify `cpa.managed=true`.
   - **Fixed**: Added `requireManagedContainer` guard (inspect + `isManaged` check → `ProviderException("docker", "InstanceNotManaged", ...)`) on all lifecycle mutations and `isManaged` filtering on idempotent clientToken lookup; added `DockerCloudProviderTest#refusesToMutateOrExposeUnlabelledContainers`.
2. **Important** — `CredentialClientRegistry.java:42-58`: single `cacheKey` per `credentialId` evicted sibling region clients.
   - **Fixed**: Added `(credentialId, secretKeyHash, scopeKey, type)` support + null guards so multi-region clients coexist while secret rotation closes all scoped entries; added `CredentialClientRegistryTest#coexistsAcrossMultipleScopesForSameSecretHashAndClosesAllOnRotation`.
3. **Important** — `CredentialService.java:76-87,245-262`: missing `provider.supportedAuthTypes()` check, missing `RUNTIME_IDENTITY` role-field rejection (`roleSessionName`/`roleSessionDurationSeconds`/`sessionPolicy`), inconsistent `providerCode` trim and `baseSource`.
   - **Fixed**: Enforced all checks + consistent trimming + `baseSource=RUNTIME` for `RUNTIME_IDENTITY`; added tests in `CredentialServiceTest`.
4. **Important** — `DockerCliEngine.java:150-166`: `ps(labelFilter)` did not validate label filter syntax.
   - **Fixed**: Added `validateLabelFilter` (`SAFE_LABEL_KEY`, no `\r`/`\n`) and `setDaemon(true)` on stream collector threads; added assertions in `DockerCliEngineTest`.
5. **Important** — `DockerCloudProvider.runInstances`: partial multi-container run could leave orphans.
   - **Fixed**: Pre-allocate all `count` IPs up front and best-effort `rmForce` created containers on failure; added `DockerCloudProviderTest#rollsBackStartedContainersWhenSecondRunFails`.
6. **Important** — Unit test gaps (`FAMILY_NOT_ALLOWED`, `NOT_AVAILABLE_IN_ZONE`, `LocalController` `JdbcTemplate` DB update, `CredentialService` duplicate name/disabled/404/paging clamps, `CredentialMasker` short strings) and stale `status.md`.
   - **Fixed**: All tests added (total 91 tests, 0 failures) and `status.md` + `common/config` readmes updated.
7. **Minor** — Added `@ToString(exclude = "externalId")` on `CreateCredentialResponse`, `Collections.unmodifiableList` in `MetadataService`, and `"subnet-devnet"` alias normalization in `DockerCloudProvider.matches`.

## Round 2 delta re-review (`cbc65ad..bd24ebc`)
- **Agent:** Agent 2 (fresh `research` subagent) · **Date:** 2026-12-01
- Verified all 7 Round-1 items fixed with zero regressions and 91/91 unit tests passing.
- **SPEC:** ✅ compliant · **Ready:** Yes
