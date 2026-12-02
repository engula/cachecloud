# Feature brief — m1-local-cloud-backend

- **Request:** Implement Milestone M1 (Local cloud backend: SPI, mock, docker provider, minimal credentials + seed, metadata endpoints, local-mode hygiene) per `docs/plans/2026-12-01-milestones.md` §3.
- **Source:** Milestones §3 (M1.1–M1.8) · Adaptor design §3.6, §3.7, §3.11, §3.12, §3.13, §4, §5.3, §10, §12.2–12.3.
- **Size:** L   **Risk:** security-relevant: yes (credential CRUD, masking, encryption, audit log, Docker CLI argument vectors, SSH bootstrap)   **Autonomy:** L1
- **In scope:**
  - M1.1: `CloudProvider` SPI, `CredentialAuthType`, `ProviderException` (+ 422 in `GlobalExceptionHandler`), `CallerIdentity`, normalized models (`provider.model.*`), `CloudProviderRegistry`, `CredentialClientRegistry`.
  - M1.2: `MockCloudProvider` (stateful fake, property-gated `cpa.mock.enabled=true`).
  - M1.3: `docker/dev-vm/Dockerfile` + `entrypoint.sh`, `cpa-dev-repo` nginx in `docker-compose.yml`, `docker/README.md`.
  - M1.4: `DockerEngine`, `DockerCliEngine` (`ProcessBuilder`, `--format {{json .}}`, fixed argument vectors), `FakeDockerEngine` (test), recorded JSON fixtures.
  - M1.5: `DockerCloudProvider`, `DockerBootstrap`, `DockerModelMapper`, `IpAllocator`, logical multi-AZ zones (`devnet-1,devnet-2`, subnets `subnet-devnet-1`, `subnet-devnet-2`, alias `subnet-devnet`), canned specs & images.
  - M1.6: `CloudCredential` / `CloudAuditLog` entities/DAOs/mappers, `CredentialService` (`RUNTIME_IDENTITY` & `AK_SK` create/page/get/delete/loadDto + auto-seed `local-docker`), `AuditLogService`, `CredentialController`.
  - M1.7: `MetadataService` (TTL cache) & `MetadataController` (`GET /v1/providers`, `regions`, `zones`, `specs` with eligibility flags, `images`).
  - M1.8: `LocalController` (`GET /v1/local/status`, `POST /v1/local/reset`).
- **Out of scope:** Operations engine / poller / VM API (M2), `cachecloud-web` integration (M3), `STS_TOKEN`/`ASSUME_ROLE` credential flows & VPC/subnet DB services (M4), real cloud SDKs (M5/M6).
- **Approvals:** maintainer confirmed M0 and approved M1 start (2026-12-01).
