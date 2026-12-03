# cloud-provider-adaptor

独立运行的云厂商适配器服务，为 CacheCloud 提供云凭证管理、区域/可用区/规格/价格/镜像查询、运行期默认启动配置、VPC/子网管理、云主机生命周期管理以及异步操作长轮询 HTTP API（`/v1/**`）。

内置后端实现：
- `aliyun` — 阿里云 ECS / VPC / STS（Java 8 OpenAPI SDK v2，详见 `provider/aliyun/package-readme.md`）
- `aws` — AWS EC2 / VPC / STS（AWS SDK for Java 2.29.52，`UrlConnectionHttpClient`，详见 `provider/aws/package-readme.md`）
- `gcp` — GCP Compute Engine v1（`google-auth-library-oauth2-http:1.24.1` + 轻量 REST，详见 `provider/gcp/package-readme.md`）
- `docker` — 本地开发容器仿真（仅 `local*` profile）
- `mock` — 无外网内存模拟云（仅 `local`/`test` 且 `cpa.mock.enabled=true`，`online` 禁用）

生产同机部署与安全加固（systemd 单元、环境文件权限、`strict` 网络守卫与日志脱敏）见 [`deploy/README.md`](deploy/README.md)。

详细设计与实施计划见：
- [Adaptor 详细设计](../docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md)
- [CacheCloud 集成详细设计](../docs/design/2026-12-01-cachecloud-cloud-vm-integration-detailed-design.md)
- [里程碑计划](../docs/plans/2026-12-01-milestones.md)

## 构建与测试

本地请使用 JDK 11（CI 使用 JDK 8）：

```bash
# 仅构建本模块
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor clean package

# 仅运行本模块单元测试
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -q -pl cloud-provider-adaptor test

# 全仓库构建（CI 一致性检查）
JAVA_HOME=/usr/lib/jvm/java-11-openjdk-amd64 mvn -B package
```

## 本地启动

1. 初始化本地 MySQL（`sql/1.0.sql`）或启动 `docker/docker-compose.yml`。
2. 设置必要环境变量并启动可执行 jar（默认端口 `8081`，actuator 端口 `8889`）：

```bash
CPA_CREDENTIAL_ENCRYPT_KEY=$(openssl rand -base64 32) \
CPA_CLIENT_CACHECLOUD_WEB_SECRET=<your-local-hmac-secret> \
CPA_BOOTSTRAP_SSH_PASSWORD=<your-local-ssh-password> \
java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar --spring.profiles.active=local
```

启用严格同 VPC 网络守卫（`strict`）：

```bash
java -jar cloud-provider-adaptor/target/cloud-provider-adaptor.jar \
  --spring.profiles.active=local \
  --cpa.network.enforce-mode=strict \
  --cpa.network.home.provider-code=docker \
  --cpa.network.home.region-id=local \
  --cpa.network.home.vpc-id=vpc-local
```

## API 端点总览与示例

所有 `/v1/**` 请求须携带四个 HMAC-SHA256 请求头（`X-CPA-Access-Key`、`X-CPA-Timestamp`、`X-CPA-Nonce`、`X-CPA-Signature`），可使用辅助脚本 `script/cpa-curl.sh` 签名调用（需设置 `CPA_AK` 与 `CPA_SK` 环境变量）：

### 1. 凭证管理（`/v1/credentials`）
| 方法与路径 | 说明 |
|---|---|
| `GET /v1/credentials` | 凭证脱敏分页列表（含 `expiresSoon` 标记） |
| `GET /v1/credentials/{id}` | 凭证详情（仅返回脱敏摘要） |
| `POST /v1/credentials` | 新增凭证（支持 `AK_SK`、`STS_TOKEN`、`ASSUME_ROLE`、`RUNTIME_IDENTITY`；`ASSUME_ROLE` 仅本次返回 `externalId`） |
| `PUT /v1/credentials/{id}` | 更新名称/描述/STS 令牌或轮换密文（轮换后自动驱逐 SDK 客户端缓存与元数据缓存） |
| `POST /v1/credentials/{id}/verify` | 实时调用云端验证凭证有效性并返回 `{ok, identity, message}` |
| `POST /v1/credentials/{id}/reset` | 强制驱逐该凭证缓存的云 SDK 客户端与元数据缓存（用于角色权限/会话变更后即时刷新） |
| `GET /v1/credentials/{id}/assume-role-template` | 生成 AWS IAM / 阿里云 RAM 最小权限策略与含 `sts:ExternalId` 的信任策略模板 |
| `DELETE /v1/credentials/{id}` | 删除凭证（仍被活跃云主机或 VPC 引用时返回 409） |

```bash
# 查看凭证列表与验证
CPA_AK=cachecloud-web CPA_SK="$CPA_SK" bash cloud-provider-adaptor/script/cpa-curl.sh GET /v1/credentials
CPA_AK=cachecloud-web CPA_SK="$CPA_SK" bash cloud-provider-adaptor/script/cpa-curl.sh POST /v1/credentials/1/verify
```

### 2. 元数据、价格表与运行期启动设置（`/v1/providers`、`/v1/prices`、`/v1/launch-settings`）
| 方法与路径 | 说明 |
|---|---|
| `GET /v1/providers` | 已启用云厂商列表 |
| `GET /v1/credentials/{id}/regions` | 区域列表（TTL 缓存） |
| `GET /v1/credentials/{id}/regions/{regionId}/zones` | 可用区列表 |
| `GET /v1/credentials/{id}/regions/{regionId}/specs` | 规格目录（融合 `VmRules` `eligible` 判定与 `price-table.json` 月度单价，支持 `zoneId` 过滤） |
| `GET /v1/credentials/{id}/regions/{regionId}/images` | 镜像列表（支持 `osType` 过滤） |
| `POST /v1/prices/reload` | 热加载 `price-table.json` |
| `GET /v1/launch-settings?credentialId=&regionId=&roleScope=` | 查询运行期默认启动设置与合并后的 `effective` 视图（`DATA/SENTINEL → DEFAULT → YAML`） |
| `PUT /v1/launch-settings` | 保存运行期默认启动设置（实时强校验可用区、合规规格、镜像与子网） |

```bash
# 查询规格目录并热加载价格表
CPA_AK=cachecloud-web CPA_SK="$CPA_SK" bash cloud-provider-adaptor/script/cpa-curl.sh \
  GET "/v1/credentials/1/regions/local/specs?zoneId=devnet-1"
CPA_AK=cachecloud-web CPA_SK="$CPA_SK" bash cloud-provider-adaptor/script/cpa-curl.sh POST /v1/prices/reload
```

### 3. 网络管理（`/v1/vpcs`、`/v1/subnets`）
| 方法与路径 | 说明 |
|---|---|
| `GET /v1/vpcs` / `POST /v1/vpcs/sync` | 分页查询与从云端同步/纳管 VPC（纳管标记 `managed=0`） |
| `POST /v1/vpcs` / `DELETE /v1/vpcs/{id}` | 异步创建（202；`strict` 模式与本地 Docker 禁止新建）与删除自建 VPC（`managed=0` 返回 409） |
| `GET /v1/subnets` / `POST /v1/subnets/sync` | 分页查询与同步/纳管子网 |
| `POST /v1/subnets` / `DELETE /v1/subnets/{id}` | 异步创建（受同 VPC 守卫校验）与删除自建子网 |

```bash
CPA_AK=cachecloud-web CPA_SK="$CPA_SK" bash cloud-provider-adaptor/script/cpa-curl.sh \
  POST /v1/vpcs/sync '{"credentialId":1,"regionId":"local"}'
CPA_AK=cachecloud-web CPA_SK="$CPA_SK" bash cloud-provider-adaptor/script/cpa-curl.sh \
  POST /v1/subnets/sync '{"credentialId":1,"regionId":"local","vpcId":"vpc-local"}'
```

### 4. 云主机生命周期（`/v1/vms`）
| 方法与路径 | 说明 |
|---|---|
| `POST /v1/vms/estimate` | 启动前估算：返回推荐/校验后规格、可用区槽位分配 `zoneAssignments`（含 `placementRole`）及 `projectedMonthlyCost` |
| `POST /v1/vms` | 异步创建云主机（202），支持 `zonePlan` 主从跨区亲和与多组 `runInstances`（部分失败保留已创建实例） |
| `GET /v1/vms` / `GET /v1/vms/{id}?refresh=false` / `GET /v1/vms/by-ip/{ip}` | 分页（支持 `zoneId`、`placementRole`、`status`、`hostPoolStatus`）、详情与按内网 IP 查询 |
| `POST /v1/vms/sync` | 从云端同步实例状态并纳管外部实例（`managed=0`） |
| `POST /v1/vms/{id}/{start,stop,reboot}` | 异步启停与重启（202） |
| `POST /v1/vms/{id}/delete` | 异步销毁（请求体 `{force, releaseDisks}`；`managed=0` 拒绝；`hostPoolStatus=REGISTERED` 需 `force=true`） |
| `PUT /v1/vms/{id}/host-pool` | 回写 CacheCloud 主机池注册状态（`REGISTERED` / `REMOVED`） |

### 5. 异步操作与长轮询（`/v1/operations`）
| 方法与路径 | 说明 |
|---|---|
| `GET /v1/operations/{id}?waitSeconds=0` | 查询单条操作；`waitSeconds` 在 `1..30` 内启用 `DeferredResult` 长轮询，到达终态立即返回，超时返回 200 及最新快照 |
| `GET /v1/operations?ids=1,2&waitSeconds=0&waitFor=any` | 批量查询或分页列表；长轮询支持 `waitFor=any|all`（必须传 `ids`，超上限返回 400） |

### 6. 本地开发重置（`/v1/local/reset`，仅 `docker.enabled=true` 且 `local*` profile）
| 方法与路径 | 说明 |
|---|---|
| `POST /v1/local/reset` | 清理本地 `cpa-vm-*` 托管容器并将对应 `cloud_vm` 记录标记为 `TERMINATED` |

### 典型响应示例

```json
// POST /v1/vms/estimate (200 OK)
{
  "success": true,
  "code": "OK",
  "message": null,
  "data": {
    "spec": { "instanceType": "dev-2vcpu-4gb", "cpu": 2, "memoryGb": 4, "arch": "x86_64", "eligible": true, "hourlyPrice": 0.02 },
    "zoneAssignments": [
      { "slotIndex": 0, "placementRole": "PRIMARY", "shardIndex": 0, "zoneId": "devnet-1", "subnetId": "subnet-devnet-1" },
      { "slotIndex": 1, "placementRole": "REPLICA", "shardIndex": 0, "zoneId": "devnet-2", "subnetId": "subnet-devnet-2" }
    ],
    "projectedMonthlyCost": 29.2,
    "warnings": []
  },
  "requestId": "9e88d183-4f19-4a2d-adfb-79fe11123620"
}
```

```json
// 跨 VPC 严格守卫拦截 (409 Conflict)
{
  "success": false,
  "code": "VPC_MISMATCH",
  "message": "目标VPC vpc-other(region local) 不是CacheCloud所在VPC vpc-local(local)...",
  "data": { "targetVpcId": "vpc-other", "targetRegionId": "local", "homeVpcId": "vpc-local", "homeRegionId": "local", "enforceMode": "strict" },
  "requestId": "e2844976-c31f-496e-8191-7e1877616fd8"
}
```

## 端口与配置

| 项目 | 值 |
|---|---|
| 应用端口 | `8081`（`online` 仅绑定 `127.0.0.1`，`local` 绑定 `0.0.0.0`） |
| Actuator 端口 | `8889`（仅暴露 `health,info,metrics,prometheus`） |
| 数据库 Schema | `cloud_provider_adaptor`（见 `sql/1.0.sql` 及 `sql/1.1.sql`） |
| API 文档 | `/swagger-ui.html`、`/v2/api-docs` |

## 统一响应与错误码

所有接口均返回 `{success, code, message, data, requestId}`：
- `400 INVALID_PARAM` — 参数或启动规则校验失败（`data` 包含 `problems[]`）
- `401 UNAUTHORIZED` / `403 FORBIDDEN` — HMAC 验签、时间窗、Nonce 重放或来源 CIDR 校验失败
- `404 NOT_FOUND` — 资源不存在
- `409 CONFLICT` / `CREDENTIAL_EXPIRED` / `CREDENTIAL_EXPIRING` / `VPC_MISMATCH` — 状态冲突、凭证过期/即将过期或跨 VPC 守卫拦截
- `422 PROVIDER_ERROR` — 云厂商调用失败，`data` 包含 `{providerCode, providerErrorCode, providerMessage, providerRequestId, throttling}`
- `500 INTERNAL_ERROR` — 未预期内部错误（不向客户端透传内部异常细节）
