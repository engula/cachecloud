# `com.sohu.cache.cloud.common`

全局公共模型与横切请求处理。

## 类清单
- `ErrorCode` — 统一错误码与 HTTP 状态码映射（`OK(200)`、`INVALID_PARAM(400)`、`UNAUTHORIZED(401)`、`FORBIDDEN(403)`、`NOT_FOUND(404)`、`METHOD_NOT_ALLOWED(405)`、`NOT_ACCEPTABLE(406)`、`CONFLICT(409)`、`CREDENTIAL_EXPIRED(409)`、`CREDENTIAL_EXPIRING(409)`、`VPC_MISMATCH(409)`、`UNSUPPORTED_MEDIA_TYPE(415)`、`PROVIDER_ERROR(422)`、`INTERNAL_ERROR(500)`）。
- `ApiResponse<T>` — 统一 JSON 响应信封 `{success, code, message, data, requestId}`，从 MDC 读取 `requestId`。
- `CpaException` — 业务与校验异常，携带 `ErrorCode` 与可选结构化 `data`。
- `PageResult<T>` — 统一分页数据结构 `{total, page, size, items}`。
- `GlobalExceptionHandler` — `@RestControllerAdvice`，将参数校验、JSON 解析、`CpaException`、`ProviderException`（422 `PROVIDER_ERROR`，携带 `{providerCode, providerErrorCode, providerMessage, providerRequestId, throttling}`）、`AsyncRequestTimeoutException`（503 兜底）及未捕获异常映射为标准 `ApiResponse`（500 不向客户端透传内部异常细节）。Spring 自身的客户端异常不再落入兜底处理器：`HttpRequestMethodNotSupportedException` → 405 `METHOD_NOT_ALLOWED`、`HttpMediaTypeNotSupportedException` → 415 `UNSUPPORTED_MEDIA_TYPE`、`HttpMediaTypeNotAcceptableException` → 406 `NOT_ACCEPTABLE`、`MissingRequestHeaderException`/`MissingServletRequestPartException` → 400 `INVALID_PARAM`、`NoHandlerFoundException` → 404 `NOT_FOUND`；这些响应预设 `Content-Type: application/json`（避免 `Accept` 不匹配时响应体写不出），且不会以 ERROR「未捕获异常」记录。
- `ApiErrorAttributes` — 实现 Spring Boot `ErrorAttributes` 的 `@Component`，接管容器级错误（未知路径 404、Servlet 级异常 500 等），使 `BasicErrorController` 返回与业务接口一致的 `{success, code, message, data, requestId}` 信封；`requestId` 依次取请求属性 `cpa.requestId`、MDC、`X-Request-Id` 头。
- `RequestIdFilter` — `OncePerRequestFilter`（顺序 `HIGHEST_PRECEDENCE + 20`，位于 `HmacAuthFilter` 之后），生成或透传 `X-Request-Id` 并写入响应头、请求属性 `cpa.requestId` 及 MDC（`requestId`、`cpaClient`）。
- `SecretMaskingConverter` — Logback `MessageConverter`（通过 `logback-spring.xml` 注册为 `%maskedMsg`），对所有日志消息中的密钥字段（JSON、带引号/无引号键值对、GCP SA `private_key`、SigV4 `Signature`、敏感环境变量）、签名/鉴权头、云厂商 AK 前缀、GCP OAuth2 令牌（`ya29.*`）及 PEM 私钥块进行统一脱敏。敏感键名采用**显式清单**（`secret`/`token`/`password`/`passwd`/`passphrase`/`private-key`/`encrypt-key`/`signature`/`authorization`/`user-data` 等的驼峰、下划线与短横线变体，含裸 `token` 键），匹配代价与日志长度成正比；不再使用「键名包含敏感核心词」的通用回溯规则（该规则为 O(N²)，长日志会拖慢写入）。因此 `secretAccessKey`、`aws_secret_access_key`、`x-amz-security-token`、`clientSecret`、`password`、`token`（含 GCP SA JSON 的不透明 refresh token）均被脱敏；`ya29.*` 令牌先于键名规则脱敏并保留 `***REDACTED_OAUTH_TOKEN***` 占位符，键名规则不会二次覆盖已脱敏的值。
- `SecretMaskingThrowableConverter` — Logback `ExtendedThrowableProxyConverter`（通过 `logback-spring.xml` 注册为 `%maskedEx`），对异常消息及嵌套 cause 堆栈复用 `SecretMaskingConverter.mask(...)` 进行脱敏，杜绝异常路径泄漏密钥。
