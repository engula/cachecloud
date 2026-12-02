# Verification log — m1-local-cloud-backend

**Branch:** `feat/cloud-provider-vm-hosts` · **Date:** 2026-12-01 · **JDK:** OpenJDK 11 (`/usr/lib/jvm/java-11-openjdk-amd64`, target 1.8)

## Unit Tests & Reactor Build
```bash
$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -pl cloud-provider-adaptor test
Tests run: 91, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
exit 0

$ JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package -q
REACTOR BUILD SUCCESS
exit 0
```

## Live Docker & API Verification
- `docker build -t cpa-dev-vm:ubuntu-22.04 cloud-provider-adaptor/docker/dev-vm` → exit 0.
- `docker compose -f cloud-provider-adaptor/docker/docker-compose.yml up -d cpa-dev-repo` → `cpa-dev-repo` started on `cpa-devnet`.
- Password-mode container (`10.228.0.21`): SSH banner `SSH-2.0-OpenSSH_8.9p1 Ubuntu-3ubuntu0.18`, `uid=400(cachecloud-open)`, `/opt/cachecloud/*` and `/data/redis` owned by `cachecloud-open`.
- RSA keypair-mode container (`10.228.0.22`): real `ssh -i <dev-rsa> cachecloud-open@10.228.0.22` succeeded and `wget -qO- http://cpa-dev-repo/redis/.gitkeep` succeeded inside the container.
- Live adaptor (`--spring.profiles.active=local --cpa.mock.enabled=true`):
  - `GET /v1/providers` → `docker` (`本地Docker(开发)`) & `mock` (`模拟云(Mock)`).
  - `GET /v1/credentials` → auto-seeded `local-docker` (`RUNTIME_IDENTITY`).
  - `GET /v1/credentials/1/regions` → `local`; `…/zones` → `devnet-1`, `devnet-2`; `…/specs?zoneId=devnet-1` → `dev-1vcpu-2gb` (`BELOW_FLOOR`), `dev-2vcpu-4gb` (eligible), `dev-2vcpu-4gb-arm` (`ARCH_NOT_ALLOWED`), `dev-4vcpu-8gb`, `dev-8vcpu-16gb`; `…/images` → `cpa-dev-vm:ubuntu-22.04`, `cpa-dev-vm:debian-12`.
  - `POST /v1/credentials` (`AK_SK` on `mock`) → 200; `GET` → `accessKeyIdMasked: "UNIT****1234"`, `identityArn: "arn:aws:sts::***0000:assumed-role/mock/mock"`; duplicate fingerprint → `409 CONFLICT`; `DELETE` → 200; `cloud_audit_log` recorded masked `CREATE`/`VIEW`/`DELETE` rows.
  - `GET /v1/local/status` → `dockerVersion: "29.4.3"`, `network.exists: true`, `images[0].exists: true`, `managedContainers: 0 → 1`; `POST /v1/local/reset` → `removedContainers: 1`, `managedContainers: 0` (leaving MySQL/Redis/nginx untouched).

## M1 Exit Checklist
- [x] `GET /v1/providers` lists `docker` (and `mock` when enabled)
- [x] `cpa-dev-vm:ubuntu-22.04` image built and documented in `docker/README.md`
- [x] Container created with static IP accepts SSH as `cachecloud-open` (password + RSA keypair)
- [x] `local-docker` credential auto-seeded
- [x] Catalog endpoints answer with eligibility flags
- [x] `/v1/local/status` and `/v1/local/reset` work with strict `cpa.managed=true` isolation
- [x] All 91 unit tests + full reactor build green
- [x] Agent 2 independent review completed and all Critical/Important issues fixed
