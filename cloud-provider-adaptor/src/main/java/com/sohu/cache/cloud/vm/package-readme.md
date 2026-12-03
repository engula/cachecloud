# `com.sohu.cache.cloud.vm`

云主机生命周期管理、运行期启动设置、合规机型选择、可用区亲和规划、同 VPC 网络守卫、SSH 密钥对导入、启动引导编排与端口探活。

## 类清单
- `entity/CloudVm`、`dao/CloudVmDao` — 对应 `cloud_vm` 表，SQL 位于 `resources/mapper/CloudVmDao.xml`。
- `entity/CloudLaunchSetting`、`dao/CloudLaunchSettingDao` — 对应 `cloud_launch_setting` 表，SQL 位于 `resources/mapper/CloudLaunchSettingDao.xml`。
- `dto/*` — 请求与视图对象（`CreateVmRequest`、`VmVO`、`PowerActionRequest`、`DeleteVmRequest`、`HostPoolStatusRequest`、`SyncVmRequest`、`SyncVmResponse`、`EstimateVmResponse`、`LaunchSettingVO`、`LaunchSettingsBundleVO`、`SaveLaunchSettingRequest`）。
- `InstanceSpecSelector` — 按 `显式请求 → roleScope 默认 → DEFAULT 默认 → YAML 默认 → 最便宜合规机型` 优先级结合 `VmRules` 选择合规机型的纯函数。
- `ZonePlanner` — 将 `zonePlan`（主从角色跨区亲和）或显式 `zoneSubnets`/`subnetId` 展开为有序槽位 `VmPlacementSlot` 的纯函数。
- `LaunchRequestValidator` — 合并校验创建请求（规格/镜像/子网/配额/角色）与保存运行期默认设置的强校验器。
- `LaunchSettingService`、`LaunchSettingController` — `/v1/launch-settings` 运行期默认启动配置的实时校验保存与 `DATA/SENTINEL → DEFAULT → YAML` 合并视图。
- `InstanceMetadataDetector` — 启动期只读探测阿里云（`100.100.100.200`）、AWS IMDSv2（`169.254.169.254`）与 GCP Metadata Server（`metadata.google.internal`）宿主机 VPC/区域（`docker`/`mock` 跳过）。
- `NetworkGuard` — 同 VPC 网络可达性守卫（`strict`/`warn`/`off`），在任何计费云 API 调用前阻断跨 VPC 误操作（409 `VPC_MISMATCH`）并在启动期自检宿主机元数据。
- `SshProbe` — TCP 22 端口可达性探测（`mock` 厂商直接短路返回 `true`）。
- `SshKeyPairService` — 按 `(credentialId, regionId, keyPairName, 公钥指纹)` 幂等导入并缓存 SSH 密钥对，日志仅输出指纹。
- `CloudInitUserData` — 为真实云厂商生成 `#cloud-config`（`password` / `keypair` 模式、创建 `cachecloud-open` 用户与目录、内核参数）并 Base64 编码，绝不打印明文密码。
- `VmBootstrapService` — 幂等确保默认安全组（自动放行主网 `home.privateIp/32`）、委托密钥对服务、为非 Docker 云厂商渲染 `CloudInitUserData`、按白名单字段构建无敏感信息的 `request_json`。
- `VmService` — 启动校验与估算、按 `(zoneId, subnetId, placementRole)` 分组创建（含 `cpa:zone`/`cpa:role`/`cpa:affinity-group` 标签与部分失败保留）、分页/详情/按 IP 查询、同步纳管、启停重启/销毁保护及主机池状态回写。
- `VmController` — `/v1/vms/**` REST 接口（异步动作返回 202，查询与回写返回 200）。
