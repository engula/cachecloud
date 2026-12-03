# `com.sohu.cache.cloud.provider.gcp`

GCP（Google Cloud Platform）Compute Engine v1 云厂商后端实现（设计文档 §3.9b、§3.10、§3.16、§3.17，Milestone M7）。

## 类清单
- `GcpClientFactory` — GCP 认证与 REST 客户端工厂（基于官方 `google-auth-library-oauth2-http:1.24.1`）：
  - 复用现有 4 类 `CredentialAuthType`（升级脚本见 `sql/1.1.sql`：扩容 `access_key_secret` 至 `TEXT`、`instance_id`/`resource_id` 至 `VARCHAR(128)`），`projectId` 从 `extraJson.projectId` 读取（缺省时依次从目标 SA 邮箱、SA JSON `project_id`、`quotaProjectId`、环境变量或 GCE Metadata Server 推断）：
    - `AK_SK` → `ServiceAccountCredentials`（`accessKeySecret` 存放完整 Service Account JSON；`accessKeyId` 省略时自动提取 `client_email`）
    - `STS_TOKEN` → OAuth2 短期 Access Token（`securityToken` 为 `ya29.*`，`extraJson.projectId` 必填，无需 AK/SK）
    - `ASSUME_ROLE` → 跨项目 Service Account Impersonation（`ImpersonatedCredentials`，`roleArn` 为目标 SA 邮箱 `<sa>@<project>.iam.gserviceaccount.com`，支持 `baseSource=STORED` 与 `baseSource=RUNTIME`）
    - `RUNTIME_IDENTITY` → `GoogleCredentials.getApplicationDefault()`（GCE Metadata / GKE Workload Identity / ADC）
  - 统一按 `(credentialId, cacheKey)`（含 `extra`）缓存 `GcpComputeClient` 至 `CredentialClientRegistry`。
- `GcpComputeClient` — Compute Engine v1 轻量 REST 客户端：
  - 使用 JDK `HttpURLConnection` + Jackson + `GoogleCredentials.getRequestMetadata()` Bearer 鉴权，零 gRPC/Netty/Protobuf/`log4j-api` 依赖。
  - 支持 `nextPageToken` 分页、`aggregated/*` 聚合、`X-HTTP-Method-Override: PATCH` 兼容 JDK8/11、`404` 静默返回 `null`（`getOrNull`），以及将 `429`/`503`/`rateLimitExceeded`/`quotaExceeded` 映射为 `ProviderException(..., throttling=true)`。
- `GcpModelMapper` — GCE REST JSON 到归一化模型的无状态转换器：
  - **关键状态语义**：GCE 中 `TERMINATED` / `SUSPENDED` 表示**已关机**（映射到 `VmStatus.STOPPED`）；真正销毁的实例返回 `404` 并从 `aggregated/instances` 消失，由 `OperationPoller` 识别为 `TERMINATED`。
  - 支持 `PROVISIONING`/`STAGING` 消歧（`START_VM` → `STARTING`）、`t2a`/`c4a` ARM64 架构识别、弃用镜像过滤、RFC1035 资源名与 GCP Label（`[a-z0-9_-]`）清洗，以及规范实例 ID `<zone>/<instanceName>`。
- `GcpCloudProvider` — `CloudProvider` 实现（`code = "gcp"`，Bean 名 `gcpCloudProvider`）：
  - **凭证校验**：刷新 OAuth2 令牌并调用 `GET /projects/{project}` 返回 `CallerIdentity{accountId=projectId, userId=saEmail, arn="gcp:project:<project>:sa:<email>"}`。
  - **元数据**：`regions`、`zones`、`machineTypes`（按 zone 或 region 聚合去重）、`images`（按 `cpa.provider.gcp.image-projects` 查询并跳过 deprecated）。
  - **网络与防火墙**：`global/networks`（自建时 `autoCreateSubnetworks=false`）、`regions/{region}/subnetworks`（GCP 子网为区域级）；`ensureSecurityGroup` 通过按网络标签（`targetTags=[sgTag]`）绑定的幂等 VPC 防火墙规则实现 SSH（`tcp:22`）、Redis（`tcp:6379-65535`）与子网内全通（`all`），并处理 `409 alreadyExists` 竞态。
  - **云主机生命周期**：
    - `runInstances` 为每台实例生成基于 `clientToken` 的确定性 UUID `requestId`；将 Base64 编码的 `userData` 解码为原始 UTF-8 `#cloud-config` 写入 GCE `metadata.user-data`（`keypair` 模式同时写入 `ssh-keys`）；仅在 `assignPublicIp=true` 时挂载 `ONE_TO_ONE_NAT`；配置 `pd-balanced` 系统盘/数据盘（`autoDelete=true`）、网络标签与规范化 labels。
    - `listInstances` 通过 `aggregated/instances` 按 region/zone/vpc/subnet/ID/IP/`cpa-role` 过滤；`start`/`stop`/`reset`/`delete`（`404` 幂等成功）。

## 依赖基线（Java 8 兼容）
- `com.google.auth:google-auth-library-oauth2-http:1.24.1`（字节码 major 52）
- `com.google.auth:google-auth-library-credentials:1.24.1`（字节码 major 52）
- `com.google.http-client:google-http-client:1.44.2` / `google-http-client-gson:1.44.2`（字节码 major 51）
- 经 `mvn dependency:tree` 验证：零 `log4j-api`、零 `io.netty`、零 gRPC 运行时（无 `grpc-netty`/`grpc-core`）。

## 真实 GCP 项目冒烟测试手册（Staging / BYOC）

> 生产推荐使用 `ASSUME_ROLE`（`baseSource=RUNTIME` 跨项目 SA 模拟）或 `RUNTIME_IDENTITY`（GCE 实例绑定 SA / Workload Identity），无需落盘长期私钥 JSON。

### 1. 跨项目 BYOC（`ASSUME_ROLE` + `baseSource=RUNTIME`）
1. 在宿主机 GCE 实例绑定调用方 Service Account（具备 `https://www.googleapis.com/auth/cloud-platform` scope）。
2. 调用 `POST /v1/credentials` 创建 `providerCode=gcp`、`authType=ASSUME_ROLE`、`baseSource=RUNTIME`、`roleArn=cachecloud-adaptor@<TARGET_PROJECT>.iam.gserviceaccount.com`（可选 `extraJson: "{\"projectId\":\"<TARGET_PROJECT>\"}"`）。
3. 调用 `GET /v1/credentials/{id}/assume-role-template` 获取 `gcloud` 授权命令（授予调用方 SA `roles/iam.serviceAccountTokenCreator` 并为目标 SA 绑定最小 Compute Engine 自定义角色）。
4. 调用 `POST /v1/credentials/{id}/verify`，预期返回 `{"ok": true, "identity": {"accountId": "<TARGET_PROJECT>", ...}}`。

### 2. 或使用 Service Account JSON（`AK_SK`）快速冒烟
1. 调用 `POST /v1/credentials`（`providerCode=gcp`、`authType=AK_SK`、`accessKeySecret=<完整 SA JSON>`；`accessKeyId` 与 `extraJson.projectId` 会自动从 JSON 提取）。
2. 依次验证只读接口：
   - `GET /v1/credentials/{id}/regions`
   - `GET /v1/credentials/{id}/regions/us-central1/zones`
   - `GET /v1/credentials/{id}/regions/us-central1/specs?zoneId=us-central1-a`
   - `GET /v1/credentials/{id}/regions/us-central1/images?osType=ubuntu`
   - `POST /v1/vpcs/sync` 与 `POST /v1/subnets/sync`
3. 在与宿主机同 VPC 的测试子网执行 `POST /v1/vms/estimate` → `POST /v1/vms`（`count=1`，如 `e2-standard-2`）→ 长轮询 `GET /v1/operations/{opId}?waitSeconds=30` 直至 `SUCCESS` → 验证宿主机 SSH 端口连通 → `POST /v1/vms/{vmId}/delete` 完成销毁并确认实例返回 404 / `TERMINATED`。
