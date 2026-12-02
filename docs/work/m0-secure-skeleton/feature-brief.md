# Feature brief — m0-secure-skeleton

- **Request:** Implement Milestone M0 (Secure skeleton) of `cloud-provider-adaptor` per `docs/plans/2026-12-01-milestones.md`.
- **Source:** Milestones §2 (M0.1–M0.7) · Plan §4–6, §8–9, §17 Phase 0–1 · Adaptor design §2.2, §3.2–3.5, §4, §5.2, §8–11.
- **Size:** M   **Risk:** security-relevant: yes (AES-256-GCM cipher, HMAC-SHA256 auth filter, startup validation)   **Autonomy:** L1
- **In scope:**
  - M0.1: Module scaffold (`pom.xml`, `cloud-provider-adaptor/pom.xml`, `CloudProviderAdaptorApplication`, `application*.yml`, `logback-spring.xml`, `README.md`, package readmes).
  - M0.2: `sql/1.0.sql` (7 tables, utf8mb4) and `docker/docker-compose.yml` (mysql, redis, `cpa-devnet`), applied locally and verified with `/actuator/health`.
  - M0.3: Common envelope & errors (`ApiResponse`, `ErrorCode`, `CpaException`, `PageResult`, `GlobalExceptionHandler`, `RequestIdFilter`).
  - M0.4: Configuration & startup checks (`CpaProperties`, `VmRules`, `StartupValidator`, `SwaggerConfig`, `SchedulingConfig`).
  - M0.5: Crypto (`CredentialCipher`, `AesGcmCredentialCipher`, `SecretFingerprint`).
  - M0.6: HMAC authentication (`HmacSigner`, `NonceCache`, `CachedBodyRequestWrapper`, `HmacAuthFilter`, `ClientKey`, `script/cpa-curl.sh`).
  - M0.7: CI parity (`mvn -B package` on JDK 11), `mvn dependency:tree` recorded in module README, `AGENTS.md` updated.
- **Out of scope:** Provider SPI / mock / docker provider (M1), credentials/metadata/network/vm/operation services (M1–M4), real cloud SDKs (M5–M6), `cachecloud-web` integration (M3).
- **Open questions:** none (pre-approved in milestones doc 2026-12-01).
- **Approvals:** scope: maintainer (2026-12-01 milestones agreement + implementor instruction).
