# `com.sohu.cache.cloud.vm`

云主机生命周期管理、运行期启动设置、合规机型选择、可用区亲和规划、同 VPC 网络守卫、SSH 密钥对导入、启动引导编排与端口探活。

## 类清单
- `entity/CloudVm`、`dao/CloudVmDao` — 对应 `cloud_vm` 表，SQL 位于 `resources/mapper/CloudVmDao.xml`（`updateSelective` 以 `update_time = update_time` 兜底，空补丁退化为无副作用 no-op，不会产生非法 SQL）。
- `entity/CloudLaunchSetting`、`dao/CloudLaunchSettingDao` — 对应 `cloud_launch_setting` 表，SQL 位于 `resources/mapper/CloudLaunchSettingDao.xml`。
- `dto/*` — 请求与视图对象（`CreateVmRequest`、`VmVO`、`PowerActionRequest`、`DeleteVmRequest`、`HostPoolStatusRequest`、`SyncVmRequest`、`SyncVmResponse`、`EstimateVmResponse`、`LaunchSettingVO`、`LaunchSettingsBundleVO`、`SaveLaunchSettingRequest`）。
- `InstanceSpecSelector` — 按 `显式请求 → roleScope 默认 → DEFAULT 默认 → YAML 默认 → 最便宜合规机型` 优先级结合 `VmRules` 选择合规机型的纯函数；默认机型在目标可用区不可用时仍会降级，但会产出告警文案（`SelectionResult.getWarning()`），由 `VmService` 写入 `estimate` 的 `warnings` 与创建操作的 `request_json`。
- `ZonePlanner` — 将 `zonePlan`（主从角色跨区亲和）或显式 `zoneSubnets`/`subnetId` 展开为有序槽位 `VmPlacementSlot` 的纯函数。副本序号跨分片递增，保证所有已配置的副本可用区/子网都会被用到。
- `LaunchRequestValidator` — 合并校验创建请求（规格/镜像/子网/配额/角色）与保存运行期默认设置的强校验器。
- `LaunchSettingService`、`LaunchSettingController` — `/v1/launch-settings` 运行期默认启动配置的实时校验保存与 `DATA/SENTINEL → DEFAULT → YAML` 合并视图。
- `InstanceMetadataDetector` — 启动期只读探测阿里云（`100.100.100.200`）、AWS IMDSv2（`169.254.169.254`）与 GCP Metadata Server（`metadata.google.internal`）宿主机 VPC/区域（`docker`/`mock` 跳过）。
- `NetworkGuard` — 同 VPC 网络可达性守卫（`strict`/`warn`/`off`），在任何计费云 API 调用前阻断跨 VPC 误操作（409 `VPC_MISMATCH`）并在启动期自检宿主机元数据。
- `SshProbe` — TCP 22 端口可达性探测（`mock` 厂商直接短路返回 `true`）。
- `SshKeyPairService` — 按 `(credentialId, regionId, keyPairName, 公钥指纹)` 幂等导入并缓存 SSH 密钥对，日志仅输出指纹。
- `CloudInitUserData` — 为真实云厂商生成 `#cloud-config`（`password` / `keypair` 模式、创建 `cachecloud-open` 用户与目录、内核参数）并 Base64 编码，绝不打印明文密码。
- `VmBootstrapService` — 幂等确保默认安全组（自动放行主网 `home.privateIp/32`、放通本次部署的**全部**子网 CIDR）、委托密钥对服务、为非 Docker 云厂商渲染 `CloudInitUserData`、按白名单字段构建无敏感信息的 `request_json`。
- `VmService` — 启动校验与估算、按 `(zoneId, subnetId, placementRole)` 分组创建（含 `cpa:zone`/`cpa:role`/`cpa:affinity-group` 标签与部分失败保留）、分页/详情/按 IP 查询、同步纳管、启停重启/销毁保护及主机池状态回写。
- `VmController` — `/v1/vms/**` REST 接口（异步动作返回 202，查询与回写返回 200）。

## 启动规则（zonePlan）

| 规则 | 说明 |
|---|---|
| `replicasPerPrimary` | 每个主节点分片的副本数，缺省 `1`；为 `0` 时不允许配置 `replicaZoneIds`。 |
| 副本可用区数量 | `replicaZoneIds` 的数量必须**等于** `replicasPerPrimary`，否则 400（避免多配的副本可用区被静默丢弃）。`replicaSubnetIds` 数量必须与 `replicaZoneIds` 一致且不能为空（每个副本都要显式指定子网）。 |
| `affinityMode` | 缺省为 `ANTI_AFFINITY`；`STRICT_ROLE_ZONE` / `ANTI_AFFINITY` 都要求副本可用区**不得**与主节点可用区相同，`ANY` 不做约束。 |
| 副本落位 | 第 r 个副本固定落在 `replicaZoneIds[r]`（分片内主从一一对应）；副本序号跨分片递增，因此所有已配置的副本可用区都会被用到。 |

## 启动配置（PUT /v1/launch-settings）语义

- **补丁语义**：请求体中**未出现**的字段保持原值不变；字段**显式为 null** 才清空该字段（`SaveLaunchSettingRequest` 用 setter 记录“字段是否出现”）。
- 校验针对**合并后的有效值**执行，避免出现“改了机型却把镜像/可用区清空”的破坏性写入。
- `roleScope` 接受 `DEFAULT / DATA / SENTINEL / PRIMARY / REPLICA`，其中 `PRIMARY`/`REPLICA` 是 `DATA` 的别名，落库统一归一为 `DATA`（与 `mapPlacementRoleToScope` 一致）。
- 默认子网必须属于目标 VPC：目标 VPC 取请求的 `vpcId`，未指定时回落到运维配置的 `cpa.network.home.vpc-id`；跨 VPC 的默认子网在保存期即被 400 拒绝。
- 并发写同一 `(credentialId, regionId, roleScope)` 时，唯一键冲突被翻译为 409 `CONFLICT`（而非原始 500）。

## 其它已固化的行为

- **SSH 模式**：实际生效的 SSH 模式只由运维配置 `cpa.bootstrap.ssh-mode` 决定，请求中的 `sshMode` 会被忽略并记录 WARN；生效模式写入创建操作的 `request_json` 便于审计。
- **多行公钥**：`cpa.bootstrap.ssh-public-key` 支持多行，每个非空、非注释行渲染为一条独立的 `ssh_authorized_keys` 条目（不再被拼成一条坏记录）；没有任何有效公钥行时 400。
- **主网 IP**：`cpa.network.home.private-ip` 必须是单个主机 IP，带掩码前缀（如 `10.0.1.5/24`）会被 400 拒绝，避免放通范围被悄悄放大到整个网段。
- **strict 模式自检**：`NetworkGuard.verifyStartupHomeNetwork` 在 strict 模式下若**探测不到**宿主机云元数据（IMDSv2 hop limit、容器无元数据路由、非云主机）会**拒绝启动**（`IllegalStateException`），不再静默降级为“只信任声明式配置”；`docker`/`mock` 无元数据概念，予以豁免。
- **部分创建失败**：幸存实例会被回填为云上真实状态（查不到时为 `UNKNOWN`），不会永远停留在 `PENDING`。
- **同步对账**：云端已消失的纳管行（`managed=0`）推进到终态 `TERMINATED`；创建崩溃残留的空 `instance_id` 行会与云上实例对账绑定，避免一台物理虚机两行记录。
- **多子网安全组放通**：创建时安全组的组内互访规则按**规划中全部槽位所在子网的 CIDR** 逐个放通（去重且保持顺序），不再只放通第一个子网；否则副本所在子网无法连上主节点，CacheCloud 集群永远不会同步。安全组创建是「只增不改」，缺失的 CIDR 后续也不会被补上。
- **状态消歧**：`GET /v1/vms/{id}?refresh=true` 用行自身的 `target_status` 消歧云厂商状态 —— 删除动作进行中（目标状态为 `TERMINATED`/`TERMINATING`）时，云厂商报的 `STOPPING`/`STOPPED` 一律按 `TERMINATING` 上报；实例已从云上消失时按 `TERMINATED` 上报（而不是 `UNKNOWN`）。
- **销毁参数透传**：`POST /v1/vms/{id}/delete` 的 `releaseDisks` 与 `force` 会原样透传给云厂商（`releaseDisks=false` 表示保留磁盘）；厂商没有等价语义时由各 provider 显式忽略并在包说明中写明。
- **操作引擎边界**：SSH 密钥对与安全组的准备在 `CREATE_VM` 操作的同步段内完成，失败会记录在该操作上（而不是只返回一个没有操作行的错误）。
- **实例名**：创建时写入确定性的 `namePrefix + (slotIndex+1)` 作为占位，云厂商回报的真实名称在首次轮询后覆盖它（AWS 的实例名见 aws 包说明：`<namePrefix>-<clientToken 摘要>-<批内序号>`，在创建后逐实例打标签，因此同一批实例不再同名）。
- **创建幂等键（`CreateVmRequest.idempotencyKey`，可选，最长 64 字符）**：
  - **不传**时行为不变：云厂商侧的 `clientToken` 由 `cloud_operation.id`（自增）派生，**每次请求都不同**，因此**调用方不得盲目重试**——HTTP/代理层超时后重发会在云上再建一批实例（第一批的行会被部分失败清理路径删掉，云上留下无 `cloud_vm` 行的孤儿实例，持续计费且无法通过适配器销毁）。
  - **传入**时 `clientToken` 改为由「幂等键 + 分组身份（凭证/区域/可用区/子网/角色/机型/数量）」派生并取 SHA-256 十六进制摘要（恰好 64 字符，不需要截断，也就没有截断碰撞）：**同一个幂等键的重复请求得到同一个 token**，云厂商据此保证只创建一批实例；**不同幂等键必然得到不同 token**。
  - 同一幂等键必须配同样的创建参数复用：参数不同（分组身份不同）会得到不同 token，等价于一次新的创建。
  - 幂等键会写进创建操作的 `request_json`（`idempotencyKey`）便于对账；它不是秘密，但同样不会出现在任何日志里。
  - 摘要化的 token 不再包含操作 id，因此重试时仍会新建 `cloud_operation` 与 `cloud_vm` 行，但云厂商返回的是**同一批实例**（不会二次计费）。
    重试回填实例 ID 会撞 `uk_instance`（`provider_code`+`region_id`+`instance_id`）唯一键，此时按「**幂等重试**」处理：
    复用已存在的行（同 `provider_code`/`region_id`/`instance_id`），删除本次新建的冗余 `PENDING` 行，
    操作结果里的 `vmIds` 指向被复用的行，轮询器据此把既有行跟踪到 `RUNNING`，
    重试因此正常返回 202（而不是 500），也不会留下永远停留在 `PENDING` 的孤儿行。
  - **不是幂等重试的重复键必须原样抛出**，不能静默合并两次不同的创建：没有幂等键、冲突的不是同一个实例、
    既有行属于另一次创建（机型/镜像/VPC/子网/可用区不一致）、既有行已 `TERMINATED` 时都按冲突报错，
    并清理本次新建的行（不留 `PENDING` 孤儿行）。
- **镜像根设备名**：镜像列表里带 `rootDeviceName` 时，创建请求（`RunVmRequest.rootDeviceName`）会原样透传，
  云厂商（AWS）因此不必为每次创建额外查询一次 AMI 元数据；镜像未上报该属性时保持为空，由云厂商自行解析。
