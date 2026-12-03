# `com.sohu.cache.cloud`

云厂商适配器服务（`cloud-provider-adaptor`）根包。

## 类清单
- `CloudProviderAdaptorApplication` — Spring Boot 入口，启用 `@MapperScan("com.sohu.cache.cloud.*.dao")` 与 `@EnableScheduling`，Banner 模式为 `LOG`。

## 子包
- `common/` — 统一响应信封、错误码、业务异常、分页模型、全局异常处理、请求追踪过滤器与 Logback 脱敏转换器
- `config/` — `cpa.*` 配置绑定、`VmRules`、启动自检校验、Swagger 与单线程调度配置
- `crypto/` — AES-256-GCM 凭证加解密与不可逆指纹计算
- `security/` — HMAC-SHA256 签名校验、重放缓存、可重读请求体包装与认证过滤器
- `provider/` — 统一云厂商 SPI、归一化模型、注册表、客户端缓存、价格目录、元数据服务及 `aliyun/`、`aws/`、`gcp/`、`mock/`、`docker/` 后端实现
- `credential/` — 云凭证持久化、加密、脱敏、验证/重置/AssumeRole 模板、审计与本地 Docker 种子初始化
- `network/` — VPC/子网同步纳管、异步创建删除与 `/v1/vpcs`、`/v1/subnets` 接口
- `operation/` — 异步操作记录、并发互斥引擎、长轮询等待注册表、后台定时轮询器与 `/v1/operations` 接口
- `vm/` — 云主机生命周期管理、运行期启动设置、合规机型选择、可用区亲和规划、同 VPC 网络守卫、SSH 密钥对导入、启动引导编排、端口探活与 `/v1/vms`、`/v1/launch-settings` 接口
