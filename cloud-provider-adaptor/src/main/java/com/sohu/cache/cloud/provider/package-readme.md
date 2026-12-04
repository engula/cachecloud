# `com.sohu.cache.cloud.provider`

云厂商抽象层（SPI）、注册表、客户端缓存、价格目录与通用元数据服务。

## 类清单
- `CloudProvider` — 统一云厂商 SPI（元数据、网络、云主机生命周期），屏蔽具体云 SDK 及 Docker 细节。
  - `deleteInstance(credential, regionId, instanceId, releaseDisks, force)`：`releaseDisks=false` 表示销毁实例但**保留磁盘**，`force` 表示强制销毁。实现方若没有等价语义（AWS/GCE 无 force 等价项，Docker/mock 无独立磁盘）必须显式忽略并在包说明中写明，绝不静默假装支持。
- `CredentialAuthType` — 凭证认证类型枚举（`AK_SK`、`STS_TOKEN`、`ASSUME_ROLE`、`RUNTIME_IDENTITY`）。
- `CallerIdentity` — `verifyCredential` 返回的调用者身份 `{accountId, userId, arn}`。
- `ProviderException` — 云端或后端调用失败异常，携带错误码、消息、请求 ID 与限流标记 `throttling`，映射为 HTTP 422。
- `CloudProviderRegistry` — 收集全部 `CloudProvider` Bean 按 `code` 分发；code 大小写不敏感；同一 code 重复注册在构造期直接抛 `IllegalStateException`（不静默覆盖）；未知 code 抛 404 `NOT_FOUND`（当前部署未注册/未启用），空 code 抛 400 `INVALID_PARAM`。
- `CredentialClientRegistry` — 按 `(credentialId, cacheKey, type)` 缓存 SDK 客户端，支持注册驱逐监听器（联动 `MetadataService.invalidate`）并在轮换/驱逐/停机时关闭 `AutoCloseable`；槽位在加载期间被驱逐时重试并关闭无处安放的客户端（不写孤儿槽位、不交出已关闭客户端）。
- `PriceTable` — 从 `classpath:price-table.json` 或外部路径加载/热重载规格按小时与包月单价；文件结构 `{"currency":"USD","providers":{"<厂商>":{"<区域>":{"<机型>":小时价}}}}`，币种显式声明（`currency()`），非法条目（null/负数/非数值/层级错乱）跳过并记日志。
- `InstanceCatalogService` — 将 `MetadataService` 返回的规格与 `PriceTable` 单价、`VmRules` `eligible` 规则融合并排序。
- `MetadataService` — 带 Guava TTL 缓存的区域/可用区/规格/镜像查询，并监听凭证驱逐事件自动失效缓存。
- `MetadataController` — `/v1/providers`、`/v1/credentials/{id}/regions/**` 与 `/v1/prices/reload`（返回 `{entries, currency}`）REST 接口。

## 子包
- `aliyun/` — 阿里云 ECS/VPC/STS 实现（`AliyunClientFactory`、`AliyunModelMapper`、`AliyunCloudProvider`）
- `aws/` — AWS EC2/VPC/STS 实现（`AwsClientFactory`、`AwsModelMapper`、`AwsCloudProvider`）
- `gcp/` — GCP Compute Engine v1 实现（`GcpClientFactory`、`GcpComputeClient`、`GcpModelMapper`、`GcpCloudProvider`）
- `docker/` — 本地开发 Docker 容器仿真实现（仅 `local*` profile）
- `mock/` — 无外网内存模拟云实现（仅 `cpa.mock.enabled=true`）
- `model/` — 与云厂商 SDK 解耦的归一化请求/响应模型
