# Implementation report — 全量审查修复（Round 1）

**分支:** `fix/cpa-review-findings` · **基线:** `5464e62`（审查文档提交） · **日期:** 2026-12-03
**范围:** `docs/work/cpa-full-code-review/code-review-01.md` 的全部 87 条发现（9 High / 32 Medium / 46 Low）
**方式:** 8 个并行只读/实现子代理，各自独立 worktree（`git worktree add` + 独立分支），严格文件归属互斥；TDD（先 RED 再 GREEN）。

---

## 1. 修复分组与分支

| 组 | worktree | 分支 | 负责包 | 修复条目 |
|---|---|---|---|---|
| G1 | `wt-common` | `fix/review-common` | `common` + `security` | C1、C2、C4、C5 |
| G2 | `wt-credential` | `fix/review-credential` | `credential` + `crypto` | R1–R7 |
| G3 | `wt-operation` | `fix/review-operation` | `operation` + `network` | O1、O2、O3、O6–O11 |
| G4 | `wt-vm` | `fix/review-vm` | `vm` | V3、V5、V7–V20 |
| G5 | `wt-docker` | `fix/review-docker` | `provider` 核心 + `docker` + `mock` | P1–P20 |
| G6 | `wt-provider` | `fix/review-provider` | `provider/{aliyun,aws,gcp,model}` | X1、X3–X18、O12 |
| G7 | `wt-batch2` | `fix/review-batch2` | `vm` + `provider`（全量）+ `operation/OperationPoller` | V1、V2、X2 + AWS `d3/d4` 分类 + Aliyun 镜像 owner |
| G8 | `wt-resources` | `fix/review-resources` | `application*.yml` + `docker-compose` + `systemd` | D1–D5 |
| G9 | `wt-batch3` | `fix/review-batch3` | `operation` + `network` + `vm` + `aws` + `credential` | V6、O5、O4、V16 + 凭证字段长度/审计截断 |

所有分支合并进 `fix/cpa-review-findings`，**无文本冲突**（文件归属互斥）；跨组语义冲突（`ErrorCode` 词汇、`OperationPoller` 状态写入、`vm` 操作锁）在合并后由完整套件验证。

---

## 2. 各组修复摘要

### G1 `common` + `security`
- **C1（High）** 新增 `HttpRequestMethodNotSupportedException`(405) / `HttpMediaTypeNotSupportedException`(415) / `HttpMediaTypeNotAcceptableException`(406) / `MissingRequestHeaderException` / `MissingServletRequestPartException` 的显式处理，兜底 500 不再吞掉 4xx；`ErrorCode` 增加 `METHOD_NOT_ALLOWED` / `NOT_ACCEPTABLE` / `UNSUPPORTED_MEDIA_TYPE`。
- **C2（Medium）** nonce 改为**验签之后**才写入重放缓存：坏签名不再消耗 nonce（客户端重试得到真实的 `bad signature`），且攻击者无法用 access key 灌爆缓存。
- **C4（Low）** 脱敏规则扩展到 `secretAccessKey` / `aws_secret_access_key` / `x-amz-security-token` / `clientSecret` / `password` 等键名（驼峰/下划线/短横线均可）。
- **C5（Low）** 新增 `common/ApiErrorAttributes`（替换 Boot 的 `DefaultErrorAttributes`），容器级错误（含 404）统一返回 API 信封，无需改 `application*.yml`。

### G2 `credential` + `crypto`
- **R1（High）** `CredentialService.create/update/delete` 加 `@Transactional`（Spring Boot 已提供 `PlatformTransactionManager`，无需新配置）：审计写失败时凭证变更一并回滚。
- **R2（Medium）** 审计写入前把 request id 截断到列宽 64（写侧修复，未动 `common/RequestIdFilter`）。
- **R3（Medium）** `verify()` 同时捕获 `CpaException`：失败一定会写 `last_verify_ok=0` 并留下 VERIFY 审计行，再按原始错误码抛出。
- **R4（Medium）** GCP OAuth2 指纹判别式改为 `oauth2:<projectId>:<sub>`（sub → JWT `sub` → token 摘要）：同项目不同主体可并存，同主体仍 409。
- **R5/R6/R7（Low）** UPDATE 审计记录更新后的名字；分页 offset 用 `long` 计算并钳制；`roleArn`/`externalId`/`sessionPolicy`/`extraJson`/`accountAlias` 加 `@Size` ⇒ 400 而非 500。

### G3 `operation` + `network`
- **O2（High）** 新增 `PENDING` 操作回收器（`OperationPoller.reapStalePendingOperations` + `selectStalePending`）：超过超时未推进的操作被标记 `FAILED(TIMEOUT)`，操作锁释放，长轮询被唤醒。
- **O1（High）** 同步不再夺取他凭证的 VPC/子网归属（`resolveOwnerCredentialId`）。
- **O3（Medium）** 轮询公平化：新增 `selectTimedOutRunning`，对未被本批选中的超时操作直接判超时；被限流跳过的分组会 `touch`，不再霸占批次头部。
- **O6（Medium）** 新增 `NetworkResourceStatus`（Available/Pending/Deleting/Failed）：同步不覆盖在途状态；创建失败把资源行标记 `Failed`。
- **O7–O11（Low）** waiter 注册异常时清理条目（不再泄漏）；`isAvailableStatus(null)` 改为 false；新增 `PageOffset`（`long` 计算 + 钳制）；outcome 不再用 null 覆盖 `resource_id`；错误码词汇统一为 `OperationErrorCode`。

### G4 `vm`
- **V3（High）** `ZonePlanner` 副本索引跨分片递增（所有副本可用区都被使用）；`LaunchRequestValidator` 校验 `replicaZoneIds.size() == replicasPerPrimary`，`ANTI_AFFINITY` 下拒绝副本可用区等于主可用区、拒绝空副本列表。
- **V5（Medium）** 部分创建失败时把幸存实例状态更新为 provider 真实状态（不可得时 `UNKNOWN`），不再永远 `PENDING`。
- **V7（Medium）** `PUT /v1/launch-settings` 改为补丁语义（未出现=保持，显式 null=清空，校验基于合并值）；默认子网按目标 VPC 校验。
- **V8–V12（Medium）** 只给 zone 时使用该 zone 的默认子网；默认机型不可用时回落**带告警**（estimate 与 create 一致）；多行公钥按行拆分；`sshMode` 不再可被请求覆盖；`strict` 模式在宿主元数据不可探测时**拒绝启动**。
- **V13–V20（Low）** 纳管实例消失转终态；孤儿行回填；空补丁不写库；实例名以 provider 上报为准；带掩码的 `private-ip` 拒绝；重复键转 409；安全组/密钥对准备移入操作引擎；`PRIMARY` scope 可存并归一到 `DATA`。

### G5 `provider` 核心 + `docker` + `mock`
- **P2（High）** `CredentialClientRegistry.get()` 在锁内复核槽位归属，驱逐后不再返回已关闭的客户端；孤儿槽位上新建的客户端会被关闭而不是泄漏。
- **P1（High）** `docker run` 失败/超时后按确定性名字清理孤儿容器，重试不再被 `Conflict: container name … already in use` 卡死。
- **P3–P7（Medium）** mock 的 token→实例映射保持一致（重试返回同一实例）；mock 按子网分配且不重复 IP；`IpAllocator` 对越界 `ip-start` 回落到首个可用地址而不是误报耗尽；`DockerBootstrap` 缺密钥材料时快速失败；幂等匹配加上分组身份与数量。
- **P8–P20（Low）** provider code 重复时启动即失败；未知 provider 改 404 且查表大小写不敏感；价格表增加 `currency` 且丢弃非法条目时告警；`inspectAll`/`imageExists` 区分「不存在」与「daemon 不可用」；内部 `cpa.*` 标签不再泄漏到用户 tag；`listSubnets` 不再重复计算 IP 池；请求的磁盘大小被记录并如实上报；`@Autowired(required=false)` 移出构造器参数；`runInstances` 不再全局加锁；mock 支持 `REBOOTING`；SSH 密码改用 `--env-file`（不再出现在命令行）。

### G6 / G7 `aliyun` / `aws` / `gcp`
- **X1（High）** AWS 根盘设备名改为读取 AMI 的 `RootDeviceName`（`Image.rootDeviceName` → `RunVmRequest.rootDeviceName`），不再靠 `osType` 猜。
- **V2（High）** SPI `deleteInstance` 增加 `releaseDisks`/`force`：AWS 先清 `deleteOnTermination`、GCP 先置 `autoDelete=false`、Aliyun 传 `DeleteWithDisks=false`+`Force`。
- **V1（High）** `SecurityGroupSpec.intraCidrs` 改为列表，多子网部署为每个网段各放通一条子网内互访规则。
- **X2（Medium-High）** `VmFilter.action` 把操作动作传到状态归一化：删除中的虚机记为 `TERMINATING`，`VmService.get(refresh=true)` 用行上的 `target_status` 消歧（不再报 `UNKNOWN`）。
- **X3–X18 / O12** AWS 三个列表接口分页、Aliyun `listImages` 按请求 `osType` 且分页上限提高、GCP label 值首字符规则、GCP 服务端 filter、Aliyun/AWS 两个过滤维度独立分块、GCP 错误码以规范 status 为主、Aliyun key pair/SG 翻页、AWS 批量实例唯一命名、分类修正等。

### G8 资源与部署
- **D1** `docker-compose` 增加一次性 `db-upgrade` 服务应用 `sql/1.1.sql`（并把该脚本的 ALTER 限定库名）；**D2** compose 容器固定 `.2/.3/.4`；**D3** systemd 单元显式设置 `CPA_LOG_DIR`；**D4** local profile 不再内置默认 SSH 口令（缺失即启动失败）；**D5** local/test profile 的 management 端口绑定 `127.0.0.1`；**C5** 未加 `spring.mvc.throw-exception-if-no-handler-found`（会破坏 Swagger 静态资源，`ApiErrorAttributes` 已覆盖信封）。

### G9 幂等、竞态与收尾
- **V6（Medium）** `POST /v1/vms` 新增可选 `idempotencyKey`：同一 key ⇒ 同一云厂商幂等 token ⇒ 重试不再重复创建实例。
- **O5（Medium）** VPC/子网创建按请求指纹复用近期操作（成功结果复用窗口 5 分钟），重试不再创建第二个云资源。
- **O4（Medium）** 删除操作在**完成时**复核引用：仍有子网/虚机引用则操作失败且资源行保留，不再产生孤儿行。
- **V16（Low）** AWS 批次内每台实例单独 `createTags` 写入唯一名称。
- **凭证小修** 审计 `client_ip` 截断；`baseSource`/`roleSessionName` 加 `@Size`。

---

## 3. 跨组收尾（由编排者执行）

- `sql/1.1.sql` 的 ALTER 加上库名限定（可在任意默认库上下文执行）。
- `deploy/systemd/cachecloud-web.service`：`ReadWritePaths` 增加 `/data`（cachecloud-web 的 online 日志目录是 `/data/logs`，此前 `ProtectSystem=strict` 下写不进去）。
- `deploy/README.md`：创建 `/data/logs` 并调整属主。
- 设计文档同步（宪法 A1）：`docs/design/2026-12-01-cloud-provider-adaptor-detailed-design.md` §3.3（ErrorCode/异常）、§3.8（SPI/模型）、§3.10（provider 行为）、§3.7（价格表）、§11（价格表格式）、**新增 §15 契约变更清单**；`docs/plans/2026-12-01-cloud-provider-adaptor-plan.md` 价格表格式。
- `AGENTS.md` 增加第 6 条（审查驱动的契约变更指向设计文档 §15）。

---

## 4. 未修复 / 有意保留

| 条目 | 原因 |
|---|---|
| R8 `external_id` 明文入库 | schema 与设计均只把 ak/sk/token 列为密文，属既定设计；仅记录为不一致 |
| C5 `spring.mvc.throw-exception-if-no-handler-found` | 会使 Swagger UI 静态资源 404；信封已由 `ApiErrorAttributes` 覆盖 |
| P16 docker 真实磁盘配额 / cloud-init user-data | dev 镜像的 `entrypoint.sh` 与存储驱动限制，需改 `docker/dev-vm`（非本轮范围），已改为如实上报 + 告警 |
| P13 价格币种随 `cloud_vm` 落库 | 需要 `provider/model` + `vm` 的字段扩展；本轮已让币种在价格表与 reload 接口上显式 |
| X13 AWS `force` 语义 | EC2 无强杀语义，忽略并记录 |
| Aliyun `DeleteWithDisks` | 固定版本 SDK 无该字段，用 SDK 的调用形态补 `DeleteWithDisks=false` 查询参数；**需真实账号冒烟验证** |
| GCP `disableAutoDelete` PATCH / AWS `modifyInstanceAttribute` | 需真实项目验证，失败时操作显式报错而非静默删盘 |
| `cloud_operation` 缺少 `(credential_id, region_id, action)` 索引 | 需要 SQL 变更，本轮未做（已记录为后续项） |

---

## 5. 后续项（follow-ups）

1. `cloud_operation` 增加 `(credential_id, region_id, action)` 索引（配合 O5 的复用查询）。
2. `sql/1.2.sql`：AWS/GCP 保留磁盘所需的 `cloud_vm` 标记列（当前仅操作 JSON 记录）。
3. cachecloud-web 侧可选地发送 `idempotencyKey`（当前不发送，行为不变）。
4. `docker/dev-vm/entrypoint.sh` 支持 cloud-init user-data 与磁盘配额（解除 P16 的剩余限制）。
5. 真实账号冒烟：Aliyun `DeleteWithDisks=false`、GCP `autoDelete=false`、AWS 保留 EBS 卷。
