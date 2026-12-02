# `com.sohu.cache.cloud.provider.docker`

本地开发模式（Docker 容器模拟云主机）实现，受 `cpa.docker.enabled=true` 控制且仅允许在 `local*` 环境下启用。

## 类清单
- `DockerEngine` — Docker 引擎抽象接口（run/stop/start/restart/rmForce/inspect/inspectAll/ps/networkInspect/networkCreate/imageExists/version）。
- `DockerCliEngine` — 基于 `ProcessBuilder` 固定参数向量（无 shell）与 Jackson 解析 `--format {{json .}}` 的 CLI 实现，带超时与参数安全校验。
- `DockerRunSpec`、`DockerInspectInfo`、`DockerPsEntry`、`DockerNetworkInfo` — 引擎边界模型（`DockerRunSpec.toString` 排除 `env`）。
- `IpAllocator` — 纯静态 IPv4 分配器，跳过网络号、网关(`.1`)、广播地址与已占用 IP。
- `DockerModelMapper` — 纯状态/规格/镜像与容器元数据映射器。
- `DockerBootstrap` — 按 `ssh-mode`（`password` / `keypair`）构造容器启动环境变量。
- `DockerCloudProvider` — 实现 `CloudProvider` SPI（`code="docker"`），维护 `cpa.managed=true` 标签隔离、`cpa-devnet` 网络与多逻辑可用区（`devnet-1`/`devnet-2`）。
- `LocalController` — 本地开发辅助接口 `GET /v1/local/status` 与 `POST /v1/local/reset`（M1.8）。
