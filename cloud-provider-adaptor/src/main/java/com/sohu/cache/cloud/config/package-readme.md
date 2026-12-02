# `com.sohu.cache.cloud.config`

应用配置属性、启动自检、API 文档与单线程调度配置。

## 类清单
- `CpaProperties` — 绑定全部 `cpa.*` 配置分组（`Security`、`Credential`、`Provider`/`Aws`、`Operation`、`Bootstrap`、`Mock`、`Docker`、`Vm`、`Network`/`Home`、`priceTableFile`），敏感字段从 `toString()` 排除。
- `VmRules` — 供纯机型选择与校验逻辑消费的只读规则视图。
- `StartupValidator` — `ApplicationRunner`（`@Order(0)`，早于本地种子初始化），启动期快速失败校验：32 字节加密主密钥、客户端密钥非空且不重复、SSH 引导凭据、AWS 区域、`docker` 模式仅限 `local*`、`strict` 网络模式主网完整配置并调用 `NetworkGuard.verifyStartupHomeNetwork()` 自检（仅输出配置名，绝不打印密钥值）。
- `SwaggerConfig` — Springfox 2.9.2 配置，扫描 `com.sohu.cache.cloud` 下 `/v1/**` 并声明四个 `X-CPA-*` 全局请求头。
- `SchedulingConfig` — 单线程 `ThreadPoolTaskScheduler`（线程前缀 `cpa-poller-`）。
