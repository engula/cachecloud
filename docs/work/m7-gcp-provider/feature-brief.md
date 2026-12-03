# Feature Brief — m7-gcp-provider (GCP Support)

- **Type:** Feature (New Cloud Provider Backend)
- **Size:** L (security-relevant: cloud credentials, OAuth2 auth, firewall rules, IMDS, log masking)
- **Branch:** `feat/cloud-provider-vm-hosts`
- **User Approved Design:** Option A (`google-auth-library-oauth2-http` + thin Compute Engine v1 REST client over `HttpURLConnection` + Jackson), zero DDL changes reusing the 4 existing `CredentialAuthType` values.
- **Design References:**
  - `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` §3.9b, §3.10, §3.16, §3.17, §10

## Scope
1. Add Java-8 compatible `com.google.auth:google-auth-library-oauth2-http` (zero `log4j-api`, zero gRPC/Netty/Protobuf, bytecode major ≤ 52).
2. Wire GCP credential validation & `extra_json` (`projectId`) loading in `CredentialService`, `CredentialClientRegistry`, `AssumeRoleTemplateService`, and `SecretMaskingConverter`.
3. Add GCP metadata detection to `InstanceMetadataDetector`.
4. Implement `provider/gcp/`: `GcpClientFactory`, `GcpComputeClient`, `GcpModelMapper`, `GcpCloudProvider` + comprehensive JUnit 4 + Mockito / local `HttpServer` unit tests.
5. Add `cpa.provider.gcp.*` config, `default-instance-type.gcp`, `price-table.json` GCP entries, `provider/gcp/package-readme.md` (with BYOC & SA JSON smoke runbook), and update docs.
6. Verify full reactor build, live `GET /v1/providers` (`aliyun`, `aws`, `docker`, `gcp`, `mock`), `local-loop.sh`, and independent Agent 2 code & security review.
