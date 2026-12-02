# `com.sohu.cache.cloud.security`

API 请求的 HMAC-SHA256 认证与防重放保护。

## 类清单
- `ClientKey` — 调用方客户端配置（`accessKey`、`secretKey`、`name`），`toString()` 隐藏密钥。
- `HmacSigner` — 纯函数 HMAC-SHA256 签名与 `MessageDigest.isEqual` 常量时间验签工具，Javadoc 中附带与 `cachecloud-web` 共享的固定测试向量。
- `NonceCache` — 基于 Guava `Cache` 的防重放缓存，键格式 `accessKey:nonce`，过期时间为 `2 × clock-skew-seconds`。
- `CachedBodyRequestWrapper` — 一次性缓存请求字节流并允许下游重复读取（`getInputStream`/`getReader`），强制限制请求体 ≤ 1 MiB。
- `HmacAuthFilter` — 认证过滤器，按顺序校验白名单、来源 CIDR（403）、请求体上限（413）、必填头、AccessKey、时间窗口、Nonce 防重放及签名（401），验签通过后设置请求属性 `cpa.client`。
- `SecurityConfig` — 通过 `FilterRegistrationBean` 注册 `HmacAuthFilter`（顺序 `HIGHEST_PRECEDENCE + 10`，先于 `RequestIdFilter`）。
