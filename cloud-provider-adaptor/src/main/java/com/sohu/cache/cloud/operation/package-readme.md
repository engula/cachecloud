# `com.sohu.cache.cloud.operation`

异步云操作记录、并发互斥引擎、后台状态轮询器与长轮询等待注册表。

## 类清单
- `OperationAction` — 异步操作动作枚举（覆盖 VM、VPC、SUBNET，含资源类型、目标状态及是否轮询）。
- `entity/CloudOperation`、`dao/CloudOperationDao` — 对应 `cloud_operation` 表，SQL 位于 `resources/mapper/CloudOperationDao.xml`。
- `dto/OperationVO` — 对外操作状态视图（含批量创建 `vmIds`）。
- `OperationWaitRegistry` — 基于 `DeferredResult` 的先注册后复查长轮询注册表，支持单条与批量 `waitFor=any|all`，终态即时唤醒、超时返回最新状态（HTTP 200）。
- `OperationService` — 同资源并发互斥校验、`PENDING → RUNNING/SUCCESS/FAILED` 流转、终态通知 `OperationWaitRegistry`、单条/批量/分页查询。
- `OperationPoller` — 单线程定时轮询器，按 `(credentialId, regionId)` 分组批量查询 VM、VPC 与子网状态，限流时跳过本轮 tick，并结合 `SshProbe` 推进操作至终态。
- `OperationController` — `/v1/operations` REST 查询与长轮询接口（`waitSeconds` 上限由 `cpa.operation.wait-max-seconds` 控制）。
