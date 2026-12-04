# `com.sohu.cache.cloud.provider.docker`

本地开发模式（Docker 容器模拟云主机）实现，受 `cpa.docker.enabled=true` 控制且仅允许在 `local*` 环境下启用。

## 类清单
- `DockerEngine` — Docker 引擎抽象接口（run/stop/start/restart/rmForce/inspect/inspectByName/inspectAll/ps/networkInspect/networkCreate/imageExists/version）。
- `DockerCliEngine` — 基于 `ProcessBuilder` 固定参数向量（无 shell）与 Jackson 解析 `--format {{json .}}` 的 CLI 实现，带超时与参数安全校验。
  - `exec` 为 `protected`，单测通过覆写它替换真实进程调用（单测不依赖本机 docker CLI）。
  - 错误判定按 docker 固定措辞锚定：`No such object` / `No such container` 才算“对象缺失”，`network not found` 之类不会被误判；批量 inspect 非零退出（且非“对象缺失”）直接报错，不再静默吞掉部分失败。
  - `imageExists` 区分“镜像不存在”与“守护进程不可用”，后者抛错而不是谎报镜像缺失。
  - 敏感环境变量（SSH 密码）只经 `--env-file`（0600 临时文件）传入，绝不出现在命令行；`buildRunCommand(spec)` 在存在敏感变量且没有 env 文件时直接拒绝构造命令。
- `DockerRunSpec`、`DockerInspectInfo`、`DockerPsEntry`、`DockerNetworkInfo` — 引擎边界模型（`DockerRunSpec.toString` 排除 `env` 与 `secretEnv`；敏感变量放在 `secretEnv`）。
- `IpAllocator` — 纯静态 IPv4 分配器，跳过网络号、网关(`.1`)、广播地址与已占用 IP；`ip-start` 越过最后一个可用主机时回退到第一个可用地址并告警（不再误报 IP 耗尽）。
- `DockerModelMapper` — 纯状态/规格/镜像与容器元数据映射器；内部 `cpa.*` 标签不会出现在用户可见 tag 里；磁盘容量优先取容器上的 `cpa.diskGb` 标签，其次才是配置默认值。
- `DockerBootstrap` — 按 `ssh-mode`（`password` / `keypair`）构造容器启动环境变量；当前模式缺少可用凭据（公钥/密码为空）时直接抛 `ProviderException` 快速失败。
- `DockerCloudProvider` — 实现 `CloudProvider` SPI（`code="docker"`），维护 `cpa.managed=true` 标签隔离、`cpa-devnet` 网络与多逻辑可用区（`devnet-1`/`devnet-2`）。
  - 幂等检查按完整分组身份（可用区/子网/角色/机型/数量）匹配 `cpa.operation` 标签；数量不符视为不完整分组并报错。
  - `docker run` 超时/失败时按确定性容器名（`cpa-vm-<cloud_vm.id>`）回收孤儿容器，重试前也会清理同名遗留容器，避免名字冲突把该虚机永久卡死。
  - 启动锁按凭证维度（不同凭证互不阻塞），静态 IP 分配单独串行化并预留，不会分配出重复地址。
  - 所有逻辑可用区共用同一个 bridge 网络，`availableIpCount` 按可用区平分地址池（按可用区求和不超过真实地址池）。
  - 开发模式不支持的启动参数（`userData`/`dataDiskGb`/`assignPublicIp`）显式告警，不静默丢弃；`systemDiskGb` 记录在 `cpa.diskGb` 标签并原样上报。
  - `deleteInstance(releaseDisks, force)`：容器没有独立磁盘，`releaseDisks` 被忽略（容器始终被删除）；`force` 与 `stopInstance` 一致，不做优雅停止等待。
- `LocalController` — 本地开发辅助接口 `GET /v1/local/status` 与 `POST /v1/local/reset`（M1.8）；可选的 `JdbcTemplate` 通过 `@Autowired(required=false)` 的 Setter 注入（构造器参数上的 `required=false` 不被 Spring 支持）。
