# Technical Spec — m7-gcp-provider (GCP Support)

**Design References:** `docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` §3.9b, §3.10, §3.16, §3.17, §10

## Functional Requirements
- **FR-1 (Credentials, Auth & Schema Migration `sql/1.1.sql`):**
  - `cloud-provider-adaptor/sql/1.1.sql` widens `cloud_credential.access_key_secret` to `TEXT` (for AES-256-GCM encrypted GCP Service Account JSON), `cloud_vm.instance_id` to `VARCHAR(128)`, and `cloud_operation.resource_id` to `VARCHAR(128)` (for `<zone>/<instanceName>` canonical IDs) without adding new tables or columns.
  - `CredentialService` deserializes `extra_json` into `provider.model.CloudCredential.extra` in both `validateAndBuild` (pre-save verify) and `loadDtoInternal`.
  - `CredentialClientRegistry.cacheKeyOf` incorporates `extra` (sorted entries) so changing `extra.projectId` invalidates cached clients.
  - For `providerCode = "gcp"`:
    - `AK_SK`: `accessKeySecret` = Service Account JSON; if `accessKeyId` is blank, auto-extract `client_email` from JSON; if `extra.projectId` is absent, auto-populate `project_id` from JSON into `extra` & persisted `extra_json`.
    - `STS_TOKEN`: `securityToken` = OAuth2 access token (`ya29.*`) + `tokenExpiration`; `accessKeyId`/`accessKeySecret` optional; requires `extra.projectId`; discriminator = `ak` if present else `oauth2:<projectId>`.
    - `ASSUME_ROLE`: `roleArn` = GCP Service Account email (`^[a-zA-Z0-9._-]+@[a-zA-Z0-9.-]+\.iam\.gserviceaccount\.com$`); supports `baseSource=STORED` (base SA JSON in `accessKeySecret`, auto-extracting `client_email` if `accessKeyId` blank) and `baseSource=RUNTIME` (host GCE/ADC identity).
    - `RUNTIME_IDENTITY`: uses ADC / GCE metadata server; `projectId` from `extra.projectId` or GCE metadata fallback.
  - `AssumeRoleTemplateService`: when `providerCode = "gcp"` (or SA email format), generates GCP IAM `roles/iam.serviceAccountTokenCreator` binding + minimum Compute Engine custom role permissions & `gcloud` CLI commands.
- **FR-2 (`GcpClientFactory` & `GcpComputeClient`):**
  - `GcpClientFactory` builds `GoogleCredentials` scoped to `https://www.googleapis.com/auth/compute` for all 4 auth types (`ServiceAccountCredentials`, `AccessToken`, `ImpersonatedCredentials`, `GoogleCredentials.getApplicationDefault()`), resolves `projectId`, and caches `GcpComputeClient` in `CredentialClientRegistry`.
  - `GcpComputeClient` issues REST calls to `https://compute.googleapis.com/compute/v1/projects/{project}/...` using `HttpURLConnection` + Jackson + Bearer token from `GoogleCredentials.getRequestMetadata()`, respects `cpa.provider.default-timeout-ms`, handles pagination (`nextPageToken`), maps `404` (on optional lookups) cleanly, and converts HTTP `4xx`/`5xx` and IO errors into `ProviderException` (setting `throttling=true` for HTTP `429`/`503` or `rateLimitExceeded`/`quotaExceeded`).
- **FR-3 (`GcpModelMapper` & `GcpCloudProvider`):**
  - `@Component("gcpCloudProvider")`, `code() = "gcp"`, `displayName() = "GCP (Google Cloud Platform)"`.
  - `verifyCredential`: refreshes credentials + `GET /projects/{project}` → `CallerIdentity{accountId=projectId, userId=saEmail, arn="gcp:project:<projectId>:sa:<email>"}`.
  - `listRegions`, `listZones`, `listInstanceSpecs` (zone `machineTypes` or region `aggregated/machineTypes`, ARM64 `t2a`/`c4a`, family & category), `listImages` (`cpa.provider.gcp.image-projects`, skips deprecated).
  - `listVpcs` / `createVpc` (`autoCreateSubnetworks=false`) / `deleteVpc`, `listSubnets` / `createSubnet` / `deleteSubnet`.
  - `ensureSecurityGroup`: idempotent VPC firewall rules scoped by `targetTags=[sgName]` for SSH (`tcp:22`), Redis (`tcp:6379-65535`), and intra-subnet (`all`), updating existing rules if CIDRs changed and ignoring `409 alreadyExists` races.
  - `ensureSshKeyPair`: validates inputs and returns deterministic `SshKeyPairRef(keyPairName, sha256Hex, false)`.
  - `runInstances`: submits `count` `instances.insert` requests with deterministic UUID `requestId` (`UUID.nameUUIDFromBytes((clientToken + "-" + i).getBytes(UTF_8))`), decodes Base64 `userData` to raw UTF-8 `#cloud-config` in `metadata.items[key=user-data]`, attaches `ONE_TO_ONE_NAT` only when `assignPublicIp=true`, boot disk (`pd-balanced`, `autoDelete=true`), optional data disk, network tag `securityGroupId`, and normalized GCP labels (`[a-z0-9_-]`). Returns canonical IDs `<zone>/<instanceName>`.
  - `listInstances` (`aggregated/instances` with region/zone/vpc/subnet/IP/ID/placementRole filtering), `getInstance` (returns `null` on `404`), `startInstance`, `stopInstance`, `rebootInstance` (`reset`), `deleteInstance`.
  - Status mapping: `PROVISIONING`/`STAGING` → `PENDING` (`STARTING` on `START_VM`), `RUNNING` → `RUNNING`, `STOPPING`/`SUSPENDING` → `STOPPING` (`TERMINATING` on `DELETE_VM`), **`TERMINATED`/`SUSPENDED` → `STOPPED`**, vanished/404 → `TERMINATED` in poller.
- **FR-4 (IMDS, Secret Masking & Config):**
  - `InstanceMetadataDetector`: detects GCP host metadata (`Metadata-Flavor: Google`, `http://metadata.google.internal/computeMetadata/v1/instance/{id,zone,network-interfaces/0/network,network-interfaces/0/ip}` → extracts `regionId` from zone, `vpcId` from network path).
  - `SecretMaskingConverter`: additionally masks JSON/KV `private_key` (SA JSON) and `ya29.[A-Za-z0-9._-]+` OAuth2 tokens.
  - `CpaProperties.Provider.Gcp` (`defaultRegion="us-central1"`, `imageProjects="ubuntu-os-cloud,debian-cloud"`), `application.yml` (`default-instance-type.gcp: e2-standard-2`), `price-table.json` GCP entries.

## Non-Functional Requirements
- Strictly Java 8 APIs & bytecode (major ≤ 52); zero `log4j-api`; zero Netty/gRPC/Protobuf conflicts.
- Zero real secrets in code/tests/logs/commits; Chinese comments & error messages.
- Full TDD unit test coverage + full reactor build + live provider discovery + independent Agent 2 code & security sign-off.
