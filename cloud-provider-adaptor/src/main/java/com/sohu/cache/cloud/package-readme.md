# `com.sohu.cache.cloud`

云厂商适配器服务（`cloud-provider-adaptor`）根包。

## 类清单
- `CloudProviderAdaptorApplication` — Spring Boot 入口，启用 `@MapperScan("com.sohu.cache.cloud.*.dao")` 与 `@EnableScheduling`，Banner 模式为 `LOG`。

## 子包
- `common/` — 统一响应信封、错误码、业务异常、分页模型、全局异常处理、请求追踪过滤器
- `config/` — `cpa.*` 配置绑定、`VmRules`、启动自检校验、Swagger 与单线程调度配置
- `crypto/` — AES-256-GCM 凭证加解密与不可逆指纹计算
- `security/` — HMAC-SHA256 签名校验、重放缓存、可重读请求体包装与认证过滤器
