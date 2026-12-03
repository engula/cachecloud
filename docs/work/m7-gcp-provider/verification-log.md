# Verification Log — m7-gcp-provider (GCP Support)

## 1. Dependency Tree & Java 8 Bytecode Verification (M7.1)
- Added aligned Java-8 Google Auth & HTTP client libraries in `cloud-provider-adaptor/pom.xml`:
  - `com.google.auth:google-auth-library-oauth2-http:1.24.1` (bytecode **major 52**)
  - `com.google.auth:google-auth-library-credentials:1.24.1` (bytecode **major 52**)
  - `com.google.http-client:google-http-client:1.44.2` & `google-http-client-gson:1.44.2` (bytecode **major 51**)
- `mvn -pl cloud-provider-adaptor dependency:tree`: confirmed zero `log4j-api`, zero `io.netty`, zero gRPC runtime, no Guava conflict.

## 2. Database Migration (`cloud-provider-adaptor/sql/1.1.sql`)
- Applied `cloud-provider-adaptor/sql/1.1.sql` to local `cpa-dev-mysql` (`cloud_provider_adaptor`):
  - `cloud_credential.access_key_secret` → `TEXT NULL` (avoids MySQL `utf8mb4` 65535-byte inline row limit while supporting ~3.2KB+ AES-256-GCM encrypted GCP Service Account JSON)
  - `cloud_vm.instance_id` → `VARCHAR(128) NULL`
  - `cloud_operation.resource_id` → `VARCHAR(128) NULL`
- Verified `sql/1.0.sql` untouched.

## 3. Unit Tests & Build (Post-Fix `74005b4`)
- `JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -pl cloud-provider-adaptor,cachecloud-web test`:
  - `cloud-provider-adaptor`: **224 / 224 passed** (0 failures, 0 errors, 0 skipped)
  - `cachecloud-web`: **43 / 43 passed** (0 failures, 0 errors, 0 skipped)
  - **Total: 267 / 267 passed** (`BUILD SUCCESS`)
- Full reactor `mvn -B clean package` verified `cachecloud-web.war` (`${CPA_CLIENT_CACHECLOUD_WEB_SECRET:}` preserved, `TaskStepMetaDao.xml` 1048 bytes) and repackaged `cloud-provider-adaptor.jar`.

## 4. Live Verification Against `cloud-provider-adaptor.jar` & MySQL
1. `GET /v1/providers` returned `['aliyun', 'aws', 'docker', 'gcp', 'mock']`.
2. Live GCP `ASSUME_ROLE` (`baseSource=RUNTIME`) credential create (`verify=false`) → `GET /v1/credentials/{id}/assume-role-template` returned 3 `gcloud` commands (`roles/iam.serviceAccountTokenCreator` + custom Compute Engine role) → deleted cleanly.
3. Live 2048-bit RSA GCP Service Account JSON (>2,000 bytes plaintext → >3,100 chars AES-256-GCM ciphertext) created via `POST /v1/credentials?verify=false`, persisted in MySQL `TEXT` column, read back via `GET /v1/credentials/{id}` fully masked, deleted cleanly, and `grep "BEGIN PRIVATE KEY"` confirmed zero private-key material in server logs.
4. Extended `cloud-provider-adaptor/script/local-loop.sh` (all 13 steps): **Exit 0**.
