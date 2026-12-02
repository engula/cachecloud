# `com.sohu.cache.cloud.provider`

云厂商抽象层（SPI）、注册表与通用元数据服务。

## 类清单
- `CloudProvider` — 统一云厂商 SPI（元数据、网络、云主机生命周期），屏蔽具体云 SDK 及 Docker 细节。
- `CredentialAuthType` — 凭证认证类型枚举（`AK_SK`、`STS_TOKEN`、`ASSUME_ROLE`、`RUNTIME_IDENTITY`）。
- `CallerIdentity` — `verifyCredential` 返回的调用者身份 `{accountId, userId, arn}`。
- `ProviderException` — 云端或后端调用失败异常，携带错误码、消息、请求 ID 与限流标记，映射为 HTTP 422。
- `CloudProviderRegistry` — 收集全部 `CloudProvider` Bean 按 `code` 分发，未知厂商抛 400 `INVALID_PARAM`。
- `CredentialClientRegistry` — 按 `(credentialId, cacheKey, type)` 缓存 SDK 客户端并在轮换/驱逐/停机时关闭 `AutoCloseable`。
- `MetadataService` — 带 Guava TTL 缓存的区域/可用区/规格/镜像查询，并结合 `VmRules` 计算规格 `eligible` 与排序。
- `MetadataController` — `/v1/providers` 与 `/v1/credentials/{id}/regions/**` 元数据 REST 接口。
