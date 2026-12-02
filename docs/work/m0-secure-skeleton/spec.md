# Spec — m0-secure-skeleton

## Stories
- As a developer/operator I want a standalone, buildable, authenticated `cloud-provider-adaptor` module with its MySQL schema and security primitives so that subsequent milestones can build provider, credential, VM and operation features on a tested foundation.

## Functional requirements (EARS)
- FR-1: WHEN `mvn -q -pl cloud-provider-adaptor clean package` runs THE SYSTEM SHALL produce an executable jar `cloud-provider-adaptor.jar` with untouched `${...}` Spring placeholders in `application.yml` and zero `log4j-api` on the classpath.
- FR-2: WHEN `sql/1.0.sql` is applied to MySQL 8 THE SYSTEM SHALL create database `cloud_provider_adaptor` and all 7 tables (`cloud_credential`, `cloud_audit_log`, `cloud_vpc`, `cloud_subnet`, `cloud_vm`, `cloud_launch_setting`, `cloud_operation`) with `utf8mb4` and required indexes, and the adaptor SHALL boot with the `local` profile and return `{"status":"UP"}` on `:8889/actuator/health`.
- FR-3: WHEN any controller throws validation errors, malformed JSON, `CpaException`, or unhandled `Exception` THE SYSTEM SHALL return the standard `ApiResponse` JSON envelope with matching HTTP status, `ErrorCode`, `requestId`, and Chinese messages; `RequestIdFilter` SHALL set `X-Request-Id` header and MDC `requestId`/`cpaClient`.
- FR-4: WHEN the application starts THE SYSTEM SHALL validate `cpa.credential.encrypt-key` (32-byte Base64), ≥1 client key, bootstrap password/public-key per `ssh-mode`, AWS default/sts regions, docker mode allowed only on `local*` profiles, and home-network completeness in `strict` mode — failing fast without logging any secret value.
- FR-5: WHEN `AesGcmCredentialCipher` encrypts plaintext THE SYSTEM SHALL output `v1:` + Base64(12-byte IV || ciphertext || 128-bit tag) with unique IV per call, decrypt round-trip faithfully, and throw `CpaException(INVALID_PARAM)` on bad prefix or wrong key; `SecretFingerprint` SHALL produce a deterministic non-reversible HMAC-SHA256 hex digest per `(provider, authType, discriminator)`.
- FR-6: WHEN an HTTP request hits `/v1/**` THE SYSTEM SHALL authenticate via HMAC-SHA256 (`X-CPA-Access-Key`, `X-CPA-Timestamp`, `X-CPA-Nonce`, `X-CPA-Signature`) in order: known key → timestamp window → per-client nonce replay cache → constant-time signature comparison, optionally enforcing `allowed-cidrs` (403) and 1 MiB body limit (413), setting request attribute `cpa.client`, while bypassing `/actuator/**`, `/v2/api-docs`, `/swagger-ui.html`, `/swagger-resources/**`, `/webjars/**`, `/csrf`, `/error` (rejecting path traversal / `;` path params from bypass).
- FR-7: WHEN `mvn -B package` runs on JDK 11 THE SYSTEM SHALL build the full reactor (`cachecloud-custom`, `cachecloud-web`, `cloud-provider-adaptor`) with all unit tests passing and `AGENTS.md` + module `README.md` (with `dependency:tree`) updated.

## Non-functional requirements
- NFR-1: Java 8 API only; Spring Boot 2.2.9.RELEASE; Maven Surefire 2.22.2 (`skipTests=false` only in `cloud-provider-adaptor`).
- NFR-2: No secrets in code, logs, responses, tests or commits; tests use fixed vectors from `tdd-conventions.md`.
- NFR-3: Chinese comments, log messages and user-facing messages; English identifiers.
- NFR-4: Unit tests deterministic (`java.time.Clock` injected, no sleeps, no real network/DB).

## Out of scope
- Provider SPI, `MockCloudProvider`, `DockerCloudProvider`, controllers under `/v1/**` (M1+).
- `ProviderException` handling in `GlobalExceptionHandler` (added in M1.1 when `ProviderException` is introduced, refined in M4.6).
- Real cloud SDK dependencies (M5/M6).

## Acceptance scenarios
- AC-1 (FR-1): GIVEN `cloud-provider-adaptor/pom.xml` WHEN `mvn -q -pl cloud-provider-adaptor clean package` runs THEN `cloud-provider-adaptor.jar` exists, `unzip -p ... BOOT-INF/classes/application.yml` retains `${CPA_CREDENTIAL_ENCRYPT_KEY}`, and `dependency:tree` has no `log4j-api`.
- AC-2 (FR-2): GIVEN Docker MySQL running with `sql/1.0.sql` applied WHEN the jar boots with `--spring.profiles.active=local` THEN all 7 tables exist and `curl -s http://127.0.0.1:8889/actuator/health` returns `{"status":"UP"}`.
- AC-3 (FR-3): GIVEN MockMvc with `GlobalExceptionHandler` and `RequestIdFilter` WHEN validation fails, `CpaException` is thrown, or `RuntimeException` is thrown THEN responses return 400 with field list, matching status/code, or 500 with `requestId`, and `X-Request-Id` is populated. → `GlobalExceptionHandlerTest`, `RequestIdFilterTest`
- AC-4 (FR-4): GIVEN invalid startup config (missing/short key, empty clients, missing bootstrap secret, docker on `online`, missing home network in `strict`) WHEN `StartupValidator.run` executes THEN it throws `IllegalStateException` without printing secret values; valid config passes; `/v2/api-docs` returns 200. → `StartupValidatorTest` + live curl
- AC-5 (FR-5): GIVEN fixed 32-byte key WHEN encrypting/decrypting and computing fingerprints THEN round-trip succeeds, IVs differ, wrong key/bad prefix throw `CpaException`, and fingerprints match per `(provider, authType, discriminator)`. → `CredentialCipherTest`, `SecretFingerprintTest`
- AC-6 (FR-6): GIVEN `HmacAuthFilter` with fixed client key WHEN unsigned, bad key, expired timestamp, reused nonce, bad signature, disallowed CIDR, oversized body, bypass path, or valid signed requests arrive THEN responses match 401/403/413/bypass/pass; live unsigned `GET /v1/providers` → 401 and `cpa-curl.sh GET /v1/providers` → 404. → `HmacSignerTest`, `NonceCacheTest`, `CachedBodyRequestWrapperTest`, `HmacAuthFilterTest` + live curl
- AC-7 (FR-7): GIVEN completed M0 tree WHEN `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package` runs THEN `BUILD SUCCESS` with 0 test failures and docs updated.

## Decisions
- 2026-12-01 — Host port 3306 and subnet `172.28.0.0/16` are occupied by other projects on this dev host; `docker/docker-compose.yml` uses `${CPA_MYSQL_PORT:-3306}`, `${CPA_REDIS_PORT:-6379}`, `${CPA_DOCKER_SUBNET:-172.28.0.0/24}` so defaults match design §12.2 while allowing local overrides without disrupting unrelated containers. (implementor)
- 2026-12-01 — `SwaggerConfig` bypasses `/swagger-resources/**` alongside `/v2/api-docs`, `/swagger-ui.html`, `/webjars/**` so Swagger UI loads cleanly without 401 on its config/resources endpoints. (implementor)
