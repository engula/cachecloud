# `com.sohu.cache.cloud.operation`

异步云操作记录、并发互斥引擎、后台状态轮询器与长轮询等待注册表。

## 类清单
- `OperationAction` — 异步操作动作枚举（覆盖 VM、VPC、SUBNET，含资源类型、目标状态及是否轮询）。
- `entity/CloudOperation`、`dao/CloudOperationDao` — 对应 `cloud_operation` 表，SQL 位于 `resources/mapper/CloudOperationDao.xml`。
  DAO 除 `selectRunning` 外另有两个兜底查询：`selectStalePending`（滞留的 `PENDING` 行）与 `selectTimedOutRunning`（已超时的 `RUNNING` 行），均按 `create_time` 过滤。
  另有 `selectRecentByAction`（同一 `(凭证, 区域, 动作)` 的最近操作），供创建类接口做幂等去重。
- `dto/OperationVO` — 对外操作状态视图（含批量创建 `vmIds`）。
- `OperationWaitRegistry` — 基于 `DeferredResult` 的先注册后复查长轮询注册表，支持单条与批量 `waitFor=any|all`，终态即时唤醒、超时返回最新状态（HTTP 200）。
  注册后的立即复查若抛异常（如操作行已被清理），会先摘除等待者再把异常交回容器，注册表不会泄漏。
- `OperationService` — 同资源并发互斥校验、`PENDING → RUNNING/SUCCESS/FAILED` 流转、终态通知 `OperationWaitRegistry`、单条/批量/分页查询。
  - 结局未携带 `resourceId` 时保留提交时的 `resource_id`，避免互斥键被抹成 NULL。
  - `findReusableCreate(...)` — 创建类接口的幂等查找：同一 `(凭证, 区域, 动作)` 且 `request_json` 中的
    `requestFingerprint` 相同的操作，仍在进行中（`PENDING`/`RUNNING`）或在新鲜窗口内已成功（`SUCCESS`）时复用，
    否则返回 `null`（调用方照常创建）。详见 network 包的「创建接口的幂等约定」。
- `RequestFingerprint` — 创建类请求指纹工具：`compute(Map)` 按键排序、值去空白后取 SHA-256 十六进制摘要；
  `extract(String requestJson)` 从 `cloud_operation.request_json` 的 `requestFingerprint` 字段取出指纹（取不到返回 null）。
- `OperationPoller` — 单线程定时轮询器，按 `(credentialId, regionId)` 分组批量查询 VM、VPC 与子网状态，限流时跳过本轮 tick（但仍刷新本组 `update_time`，避免长期占据批次头部饿死其他操作），并结合 `SshProbe` 推进操作至终态。
  - **滞留 `PENDING` 回收**：`submit()` 先以 `PENDING` 落库、调用厂商后才转 `RUNNING`，若进程在两者之间被中断，该行会永远停在 `PENDING`（轮询器只捞 `RUNNING`，互斥检查却计 `PENDING+RUNNING`），
    导致该 `resource_id` 上的后续操作永久 409。轮询器每轮先按 `create_time` 超过 `cpa.operation.timeout-minutes` 回收这类行，置为 `FAILED(TIMEOUT)` 并唤醒等待中的长轮询。
  - **超时兜底**：整体超时只依赖 `create_time`，因此未进入本轮批次（`BATCH_LIMIT=50`）的 `RUNNING` 操作同样会被判超时，不会永远 `RUNNING` 下去占用资源互斥。
  - **厂商状态为空不算可用**：VPC 状态为 null 时不判定 `CREATE_VPC` 成功（与虚机路径一致）。
  - **动作上下文下发给云厂商**：每轮轮询把本组 VM 操作的动作写入 `VmFilter.action`（`OperationAction`），云厂商据此消歧状态（删除中的实例被报成 `STOPPING` 时映射为 `TERMINATING`）。同组动作一致时用该动作；动作不一致时以 `DELETE_VM` 优先（误报 `STOPPING` 会让虚机在实例消失后被判定为 `UNKNOWN`，而 `pending → STARTING` 只是信息性差异）。分组与查询次数不变（仍是每 `(credentialId, regionId)` 每轮一次 `listInstances`）。
  - **创建失败标记**：创建类操作失败/超时时，把对应 `cloud_vpc` / `cloud_subnet` 行标记为 `Failed`（见 network 包的 `NetworkResourceStatus`）。
  - **删除失败标记**：`DELETE_VPC` / `DELETE_SUBNET` 失败（厂商报错、凭证过期、30 分钟超时、仍有引用）时同样把资源行标记为 `Failed`。
    行若停留在 `Deleting`（在途状态），同步不会把它恢复成 `Available`，对外就只会一直显示「正在销毁」；落到 `Failed` 后同步才能纠正它。
  - **创建行的回退跟踪**：幂等重试复用既有 `cloud_vm` 行时，那一行的 `create_operation_id` 仍属于首次创建的操作，
    轮询器因此按操作结果 JSON 里的 `vmIds` 回退跟踪被复用的行，否则该操作永远等不到虚机就绪、只能等到 30 分钟超时。
  - **删除完成前复查引用**：`DELETE_VPC` 在云上已消失、准备删掉 `cloud_vpc` 行之前会**复查是否仍有子网行引用该 VPC**，
    `DELETE_SUBNET` 同理复查是否仍有活跃云主机挂在该子网上；仍有引用时操作置 `FAILED(CONFLICT)` 并**保留资源行**，
    不再出现「VPC 行被删、子网行变成孤儿（schema 无外键）、子网操作只能等到 30 分钟超时」的结局。
    注意这是**完成时刻**的复查：提交时刻的“无子网/无云主机”守卫看不到并发中的创建操作。
- `OperationErrorCode` — `cloud_operation.error_code` 的 CPA 级错误码词汇表（见下）。
- `PageOffset` — 分页参数归一化与偏移量计算（`page`/`size` 归一 + 偏移量用 long 计算并校验），operation 与 network 两个包共用同一份分页口径。
- `OperationController` — `/v1/operations` REST 查询与长轮询接口（`waitSeconds` 上限由 `cpa.operation.wait-max-seconds` 控制）。
  批量查询（`ids=`）会**先校验每个操作 id 都存在**：不存在的 id 立即 404 `NOT_FOUND`（消息里点名缺失的 id），
  而不是白等满 `waitSeconds` 后只返回存在的那几条。

## `cloud_operation.error_code` 词汇表
| 取值来源 | 示例 | 说明 |
|---|---|---|
| `ErrorCode` 枚举名 | `INVALID_PARAM`、`CONFLICT`、`CREDENTIAL_EXPIRED` | CPA 自身的校验/凭证类失败 |
| 包内常量 `OperationErrorCode.TIMEOUT` | `TIMEOUT` | 操作整体超时（依据 `create_time` 与 `cpa.operation.timeout-minutes`） |
| 厂商原始错误码 | `ImageNotFound`、`StartFailed` | 厂商侧错误码，厂商错误文本同时写入 `error_message` |

`ErrorCode` 位于 `common` 包（不在本次改动范围内），因此超时码没有加入该枚举，而是在本包以常量形式定义，
取值与设计文档的 `FAILED(TIMEOUT)` 保持一致。厂商原始错误码不做前缀改写，以保持既有对外契约
（`cachecloud-web` 按原始码打印日志）；若要彻底统一为 `ErrorCode` 枚举，需要同时改动 `common/ErrorCode` 与 `vm` 包的既有断言。
