# `com.sohu.cache.cloud.provider.aws`

AWS（Amazon Web Services）EC2 / VPC / STS 云厂商后端实现（设计文档 §3.9、§3.10、§3.14、§3.17，Milestone M6）。

## 类清单
- `AwsClientFactory` — AWS SDK for Java 2.x 客户端工厂：
  - 支持 4 种凭证认证模式：
    - `AK_SK` → `StaticCredentialsProvider(AwsBasicCredentials)`
    - `STS_TOKEN` → `StaticCredentialsProvider(AwsSessionCredentials)`
    - `ASSUME_ROLE` → `StsAssumeRoleCredentialsProvider`（自动后台刷新；支持 `baseSource=STORED` 静态基凭证与 `baseSource=RUNTIME` 宿主机 `DefaultCredentialsProvider` 跨账号 BYOC，并携带 `roleSessionName`、`externalId`、`durationSeconds`、`policy`）
    - `RUNTIME_IDENTITY` → `DefaultCredentialsProvider.create()`（EC2 IMDSv2 / IRSA / ECS Task Role）
  - 统一使用 `UrlConnectionHttpClient`（已排除 `netty-nio-client` 与 `apache-client`），连接与读取超时取 `cpa.provider.default-timeout-ms`。
  - 所有 `Ec2Client`、`StsClient`、底层 `baseSts` 与 `StsAssumeRoleCredentialsProvider` 均注册至 `CredentialClientRegistry`，在密钥轮换、驱逐或应用停机时自动 `close()`；临时未持久化凭证（`id == null`）通过 `openStsClient()` 返回 `StsClientHandle`，关闭时完整释放整条 AssumeRole 依赖链。
- `AwsModelMapper` — AWS SDK v2 响应到归一化模型的无状态转换器：
  - 状态映射含 `pending` 消歧（`OperationAction.START_VM` → `STARTING`，其他 → `PENDING`）及 `shutting-down` → `TERMINATING`；消歧上下文来自 `VmFilter.action`（`listInstances` 时由轮询器下发，`getInstance` 时动作未知、保持默认映射）。
  - 规格映射支持 `vCpuInfo.defaultVCpus`、`memoryInfo.sizeInMiB`、`x86_64`/`arm64`（含 Graviton `g` 家族回退）、短族名与 `memory`/`compute`/`general`/`local` 分类（`i3`/`i3en`/`i4` 为本地 NVMe 存储优化型、`d3`/`d3en`/`d4` 为本地 HDD 密集存储优化型，都归为 `local` 而非 `memory`）。
  - 限流错误判定覆盖 `RequestLimitExceeded`、`Throttling`、`ThrottlingException`、`TooManyRequestsException`、`RequestThrottled`、`EC2ThrottledException` 以及 HTTP `429`/`503`。
  - `toImage` 原样透传 AMI 的 `RootDeviceName`（归一化模型 `Image.rootDeviceName`）。
- `AwsCloudProvider` — `CloudProvider` 实现（`code = "aws"`，Spring Bean 名 `awsCloudProvider`）：
  - **凭证校验**：`StsClient.getCallerIdentity`（临时调用自动释放句柄）。
  - **元数据**：`describeRegions(allRegions=false)`、`describeAvailabilityZones(state=available)`、`describeInstanceTypeOfferings` + ≤100 批 `describeInstanceTypes(instanceTypesWithStrings)`、`describeImages`（按 `cpa.provider.aws.image-owner-ids`、`state=available`、`virtualization-type=hvm`、`root-device-type=ebs` 过滤，**按 `NextToken` 翻页**，单页 1000 条）。
  - **网络**：`describeVpcs` / `createVpc`（自动打 `Name` 标签）/ `deleteVpc`、`describeSubnets` / `createSubnet`（自动打 `Name` 标签）/ `deleteSubnet`；`ensureSecurityGroup` 幂等补齐入站规则（TCP 22、TCP 6379-65535、子网内 `-1`），其中**每个子网 CIDR 一条组内互访规则**（多子网部署时逐条授权，缺一条副本就无法与主节点通信）；`ensureSshKeyPair` 比对 MD5/SHA-256 指纹，冲突时派生 `<name>-<fp8>` 导入、绝不覆盖旧密钥。
  - **云主机生命周期**：
     - `runInstances`：严格遵守 AWS API 规则——当 `assignPublicIp=true` 时通过 `NetworkInterfaces(deviceIndex=0, subnetId, groups, associatePublicIpAddress=true)` 指定网卡且不设顶层 `subnetId`/`securityGroupIds`；`assignPublicIp=false` 时设顶层 `subnetId`/`securityGroupIds`。`userData` 由 `CloudInitUserData` 预先 Base64 编码后原样透传；支持 gp3 系统盘/数据盘（`deleteOnTermination=true`）。
     - **每实例唯一名称**：EC2 的 `tagSpecifications` 对整批实例生效（一批只能有一个 `Name`），因此批次标签里**不再下发 `Name`**，
       实例名在创建成功后逐个 `createTags` 写入，格式为 `<namePrefix>-<clientToken 摘要 8 位>-<批内序号>`：
       摘要用于区分同一次创建中的不同分组（多可用区/多子网分组各自持有不同的 `clientToken`），序号用于区分同一分组内的实例。
       同一批次内不再出现「所有实例同名」。打标签失败只记录 WARN（实例已创建，只是缺少名称），不会让创建整体失败。
    - **根盘设备名（X1 修复）**：根卷按 AMI 自带的 `RootDeviceName` 绑定，**严禁按客户端传入的 `osType` 猜测**。取值顺序：① `RunVmRequest.rootDeviceName`（调用方透传）；② 创建前调用 `describeImages(imageIds=[ami])` 读取 AMI 的 `RootDeviceName`；③ 两者都没有时回退到显式常量 `AwsCloudProvider.DEFAULT_ROOT_DEVICE_NAME = "/dev/sda1"` 并打印告警（若与实际 AMI 不符，EC2 会直接返回 `InvalidBlockDeviceMapping` 快速失败，而不是静默挂错根盘）。
    - `listInstances` 支持超过 100 项的 `instanceIds` / `privateIps` **按维度独立分批**（EC2 的多个 Filter 之间是 AND 关系，id 与 IP 混在同一请求会漏掉跨分片的实例），合并后按 instanceId 去重；支持 `vpc-id`、`subnet-id`、`availability-zone` 与 `cpa:role` 标签过滤。
    - `getInstance` 对 `InvalidInstanceID.NotFound` 静默返回 `null`。
    - `startInstance` / `stopInstance(force)` / `rebootInstance` / `deleteInstance(releaseDisks, force)`。
      - `releaseDisks=false`：**先**用 `modifyInstanceAttribute(blockDeviceMappings)` 把实例块设备映射的 `deleteOnTermination` 置为 `false`（保留 `volumeId`），**再** `terminateInstances`，EBS 卷因此在实例终止后存活；`releaseDisks=true` 时保持原行为（不调用 `modifyInstanceAttribute`）。
      - `force`：EC2 的 `TerminateInstances` **没有**强制销毁的等价选项，该参数被忽略（与 `rebootInstance(force)` 的处理方式一致）。
  - **分页上限告警**：`describeImages` / `describeVpcs` / `describeSubnets` / `describeInstances` 达到 50 页上限时打印 WARN，避免静默截断。
  - 统一异常处理：所有 `AwsServiceException` / `SdkClientException` 转换为 `ProviderException`（携带错误码、请求 ID 与 `throttling` 标记，由全局处理器返回 HTTP 422）。

## 依赖基线（Java 8 兼容）
- `software.amazon.awssdk:bom:2.29.52`
  - `software.amazon.awssdk:ec2`（排除 `netty-nio-client`、`apache-client`）
  - `software.amazon.awssdk:sts`（排除 `netty-nio-client`、`apache-client`）
  - `software.amazon.awssdk:url-connection-client`
- 经 `mvn dependency:tree` 与 `javap -v` 验证：零 `log4j-api`、零 `io.netty`、零 `apache-client`，字节码主版本号为 `52`（JDK 8）。

## 真实 AWS 账号冒烟测试手册（Staging / BYOC）

> 生产推荐使用 `ASSUME_ROLE`（`baseSource=RUNTIME`）或 `RUNTIME_IDENTITY`，无需落盘长期 AK/SK。以下步骤在具备合法 AWS 测试账号的预发宿主机执行。

### 1. 准备跨账号 BYOC（`ASSUME_ROLE` + `baseSource=RUNTIME`）
1. 在宿主机 EC2 实例绑定 IAM Instance Profile（授予 `sts:AssumeRole` 目标角色权限）。
2. 调用 `POST /v1/credentials` 创建 `providerCode=aws`、`authType=ASSUME_ROLE`、`baseSource=RUNTIME`、`roleArn=arn:aws:iam::<TARGET_ACCOUNT>:role/cachecloud-provider` 的凭证，记录响应中的 `id` 与 `externalId`。
3. 调用 `GET /v1/credentials/{id}/assume-role-template` 获取带 `sts:ExternalId` 条件的信任策略与最小权限 IAM 策略，在目标账号完成角色配置。
4. 调用 `POST /v1/credentials/{id}/verify`，预期返回 `{"ok": true, "identity": {"accountId": "<TARGET_ACCOUNT>", "arn": "arn:aws:sts::..."}}`。

### 2. 或使用临时 `STS_TOKEN` 快速冒烟
1. 使用 `aws sts get-session-token` 获取临时凭证后通过 `POST /v1/credentials`（`authType=STS_TOKEN`）录入并执行 `verify`。
2. 依次验证只读接口：
   - `GET /v1/credentials/{id}/regions`
   - `GET /v1/credentials/{id}/regions/us-east-1/zones`
   - `GET /v1/credentials/{id}/regions/us-east-1/specs?zoneId=us-east-1a`
   - `GET /v1/credentials/{id}/regions/us-east-1/images?osType=ubuntu`
   - `POST /v1/vpcs/sync` 与 `POST /v1/subnets/sync`（确认 `managed=0` 纳管）
3. 在与宿主机同 VPC 的测试子网执行 `POST /v1/vms/estimate` → `POST /v1/vms`（`count=1`，最小合规机型 `m6i.large` 或 `t3.medium`）→ 长轮询 `GET /v1/operations/{opId}?waitSeconds=30` 直至 `SUCCESS` → 验证宿主机 SSH 端口连通 → `POST /v1/vms/{vmId}/delete` 完成销毁并确认实例进入 `TERMINATED`。
