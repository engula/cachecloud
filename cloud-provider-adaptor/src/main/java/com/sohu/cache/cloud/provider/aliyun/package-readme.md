# `com.sohu.cache.cloud.provider.aliyun`

阿里云（Alibaba Cloud）ECS / VPC / STS 云厂商适配器实现（Milestone M5，对应详细设计 §3.8、§3.10、§3.14、§3.17）。

## 类清单
- `AliyunClientFactory` — 依据 `CredentialAuthType` 构造 `com.aliyun.credentials.Client`（`AK_SK`→`access_key`、`STS_TOKEN`→`sts`、`ASSUME_ROLE`→`ram_role_arn`、`RUNTIME_IDENTITY`→默认链 `new Client()`），通过 `CredentialClientRegistry` 按 `(credentialId, secretKeyHash, scope)` 缓存区域级 `ecs20140526.Client`、`vpc20160428.Client` 及全局 `sts20150401.Client`。
- `AliyunModelMapper` — 纯函数映射器：ECS 状态表（含 `DELETE_VM` 下 `Stopping→TERMINATING` 消歧，消歧上下文来自 `VmFilter.action`，由 `listInstances` 时的轮询器下发）、内存 MiB→GB 向上取整、规格族/架构（含倚天 `ecs.*y.*` ARM64 回退识别）、镜像 OS 归一化、CallerIdentity 以及限流错误码判定；`toVpc` 在 VPC 无名时回退到 `vpcId`（与 AWS / GCP 映射器一致）。
- `AliyunCloudProvider` — `@Component("aliyunCloudProvider")`，`code()="aliyun"`，通过统一 `invoke()` 将 `TeaException` / `TeaUnretryableException` 映射为 `ProviderException`（HTTP 422，保留 `providerRequestId` 与 `throttling` 标记）。

## 阿里云专有行为与限制（M5.5）
1. **RunInstances 显式凭据规则（§3.17）：** 阿里云 ECS 创建实例要求提供显式登录凭据。当 `RunVmRequest.sshKeyPairName` 已绑定时传入 `KeyPairName`；当未配置公钥（如纯密码模式）时，自动生成一次性 24 位随机复杂密码（含大写、小写、数字、特殊字符）传入 `Password` 并在调用后即刻丢弃（绝不落库或打印日志），CacheCloud 统一通过 `CloudInitUserData` 创建的 `cachecloud-open` 账户登录。
2. **`ASSUME_ROLE` + `baseSource=RUNTIME` 限制（plan §16 #6）：** `credentials-java` 的 `ram_role_arn` 需基础 AK/SK，v1 明确拒绝阿里云 `baseSource=RUNTIME`（返回 `400 INVALID_PARAM`），跨账号请使用 `baseSource=STORED` 并配合 `GET /v1/credentials/{id}/assume-role-template` 获取 RAM 最小权限与 `sts:ExternalId` 信任策略模板。
3. **状态机与 `Starting` 状态：** `Pending→PENDING`、`Starting→STARTING`、`Running→RUNNING`、`Stopping→STOPPING`（销毁动作下映射 `TERMINATING`）、`Stopped→STOPPED`；实测销毁后实例从 `DescribeInstances` 消失即视为 `TERMINATED`。
4. **停机不收费与强制销毁：** `stopInstance` 显式传 `StoppedMode=StopCharging`；`deleteInstance(releaseDisks, force)` 把 `force` 原样映射为 `DeleteInstanceRequest.Force`。
   - `releaseDisks=false`（保留云盘）：当前 `ecs20140526` SDK 的 `DeleteInstanceRequest` 模型**没有**暴露 `DeleteWithDisks` 参数，因此这里复用 SDK 生成代码的调用方式（`callApi(Params, OpenApiRequest, RuntimeOptions)`，`Action=DeleteInstance`、`Version=2014-05-26`），只在查询参数里额外带上 `DeleteWithDisks=false`；`releaseDisks=true` 时走 SDK 生成方法（API 默认即释放磁盘）。
5. **限流错误码：** `Throttling`、`Throttling.User`、`Throttling.API`、`Throttling.System`、`RequestLimitExceeded`、`FlowControl`、`ServiceUnavailable` 均映射 `throttling=true`，驱动 `OperationPoller` 跳过本轮 tick 而非误判操作失败。
6. **SSH 密钥对防覆盖：** `ensureSshKeyPair` 比对 OpenSSH 公钥 MD5 指纹；同名同指纹直接复用，同名异指纹自动派生 `<keyPairName>-<sha256前8位>` 导入，绝不覆盖或删除既有密钥对；名称或公钥为空时直接返回 `INVALID_PARAM`（不再抛 NPE）。
7. **镜像目录的 OS 过滤：** `DescribeImages` 的 `OSType` 只接受 `linux` / `windows`，因此请求的 `osType` 归一化后只有 `windows` 直传，其余（`ubuntu`/`centos`/`rocky`/`debian`/`alinux`/空）统一按 `linux` 下推；客户端侧仍按归一化词表二次过滤。
   - **镜像归属账号不再硬编码：** `DescribeImages` 不再固定下发 `ImageOwnerAlias=system`（那会让账号自建的私有镜像永远查不到、调用方只看到「镜像未找到」）。默认不下发该参数，此时接口同时返回公共镜像与账号自建的私有镜像；如需限定归属账号，可在凭证扩展字段 `extraJson` 里配置 `imageOwnerAlias`。
8. **分页与上限：** `DescribeImages` / `DescribeVpcs` / `DescribeVSwitches` / `DescribeInstances` 均有页数上限（镜像默认 20 页、其余 50 页，单页 50/100 条），达到上限时打印 WARN 而非静默截断；镜像页数上限可通过 `AliyunCloudProvider(clientFactory, maxImagePages)` 构造参数调整。
9. **同名对象查找必须扫描全部页面：** 安全组（`DescribeSecurityGroups`）与密钥对（`DescribeKeyPairs`）按名称查找时逐页扫描（单页 50 条），避免「第 2 页才存在」时被误判为不存在而创建重复资源。
10. **安全组必须限定 VPC：** `ensureSecurityGroup` 缺少 `vpcId` 时直接返回 `INVALID_PARAM`；有 `vpcId` 时按 `VpcId + SecurityGroupName` 精确查找，绝不复用其它 VPC 里的同名安全组。
12. **组内互访按子网逐条放通：** `ensureSecurityGroup` 对 `SecurityGroupSpec.intraCidrs` 里的**每个**子网 CIDR 各授权一条 `all/-1/-1` 规则（按 `协议|端口|CIDR` 幂等去重），多可用区/多子网部署时不再只放通第一个子网，否则副本无法与主节点通信、CacheCloud 集群永远不会同步。
11. **实例过滤分批：** `DescribeInstances` 的 `InstanceIds` / `PrivateIpAddresses` 单次上限均为 100，两个维度**各自独立分批**（每次请求只带一个维度）后按 instanceId 合并，避免把未分批的兄弟维度一起下发导致请求被拒。

## 依赖基线（Java 8 兼容，无 `log4j-api`、无 Kotlin）
- `com.aliyun:ecs20140526:8.12.0`
- `com.aliyun:vpc20160428:8.5.1`
- `com.aliyun:sts20150401:1.2.0`
- `com.aliyun:credentials-java:1.0.8`
- 传递依赖：`com.aliyun:tea:1.4.1`、`com.aliyun:tea-openapi:0.3.20`、`com.squareup.okhttp3:okhttp:3.14.9`（Java 8 字节码，major version 51）。

## 真实账号冒烟测试手册（需运维提供测试账号）
1. 准备独立测试账号与至少 1 个专有网络 VPC 及 vSwitch；在 `cpa.network.home.*` 配置运维机所在主网（或 `test` 环境下使用 `warn` 模式）。
2. 创建 `AK_SK` 凭证（`POST /v1/credentials`）与 `ASSUME_ROLE` (`baseSource=STORED`) 凭证，确认 `POST /v1/credentials/{id}/verify` 返回 RAM 身份 ARN，且 `GET /v1/credentials/{id}/regions/{regionId}/specs?zoneId=...` 返回可用区规格。
3. 调用 `POST /v1/vms` 创建 1 台 `ecs.g7.large` 实例，使用 `GET /v1/operations/{opId}?waitSeconds=30` 等待到达 `SUCCESS`（含 22 端口探活）。
4. 使用 CacheCloud 全局 RSA 私钥（`keypair` 模式）或密码（`password` 模式）验证 `ssh cachecloud-open@<privateIp>` 登录成功且 `/opt/cachecloud`、`/data/redis` 属主正确。
5. 依次执行 `stop` → `start` → `delete`，确认 `StoppedMode=StopCharging` 生效且销毁后实例从云端消失、`cloud_vm.status=TERMINATED`。
