# `com.sohu.cache.cloud.common`

全局公共模型与横切请求处理。

## 类清单
- `ErrorCode` — 统一错误码与 HTTP 状态码映射（`OK(200)`、`INVALID_PARAM(400)`、`UNAUTHORIZED(401)`、`FORBIDDEN(403)`、`NOT_FOUND(404)`、`CONFLICT(409)`、`CREDENTIAL_EXPIRED(409)`、`CREDENTIAL_EXPIRING(409)`、`VPC_MISMATCH(409)`、`PROVIDER_ERROR(422)`、`INTERNAL_ERROR(500)`）。
- `ApiResponse<T>` — 统一 JSON 响应信封 `{success, code, message, data, requestId}`，从 MDC 读取 `requestId`。
- `CpaException` — 业务与校验异常，携带 `ErrorCode` 与可选结构化 `data`。
- `PageResult<T>` — 统一分页数据结构 `{total, page, size, items}`。
- `GlobalExceptionHandler` — `@RestControllerAdvice`，将参数校验、JSON 解析、`CpaException`、`ProviderException`（422 `PROVIDER_ERROR`，携带 `{providerCode, providerErrorCode, providerMessage, providerRequestId, throttling}`）、`AsyncRequestTimeoutException`（503 兜底）及未捕获异常映射为标准 `ApiResponse`（500 不向客户端透传内部异常细节）。
- `RequestIdFilter` — `OncePerRequestFilter`（顺序 `HIGHEST_PRECEDENCE + 20`，位于 `HmacAuthFilter` 之后），生成或透传 `X-Request-Id` 并写入响应头及 MDC（`requestId`、`cpaClient`）。
- `SecretMaskingConverter` — Logback `MessageConverter`（通过 `logback-spring.xml` 注册为 `%maskedMsg`），对所有日志消息中的密钥字段（JSON、带引号/无引号键值对、GCP SA `private_key`、SigV4 `Signature`、敏感环境变量）、签名/鉴权头、云厂商 AK 前缀、GCP OAuth2 令牌（`ya29.*`）及 PEM 私钥块进行统一脱敏。
- `SecretMaskingThrowableConverter` — Logback `ExtendedThrowableProxyConverter`（通过 `logback-spring.xml` 注册为 `%maskedEx`），对异常消息及嵌套 cause 堆栈复用 `SecretMaskingConverter.mask(...)` 进行脱敏，杜绝异常路径泄漏密钥。
