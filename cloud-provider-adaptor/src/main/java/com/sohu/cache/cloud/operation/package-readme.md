# `com.sohu.cache.cloud.operation`

异步云操作记录、并发互斥引擎与后台状态轮询器。

## 类清单
- `OperationAction` — 异步操作动作枚举（含资源类型、目标状态及是否轮询）。
- `entity/CloudOperation`、`dao/CloudOperationDao` — 对应 `cloud_operation` 表，SQL 位于 `resources/mapper/CloudOperationDao.xml`。
- `dto/OperationVO` — 对外操作状态视图（含批量创建 `vmIds`）。
- `OperationService` — 同资源并发互斥校验、`PENDING → RUNNING/SUCCESS/FAILED` 流转、单条/批量/分页查询。
- `OperationPoller` — 单线程定时轮询器，按 `(credentialId, regionId)` 分组批量查询实例并结合 `SshProbe` 推进操作至终态（M2.2）。
- `OperationController` — `/v1/operations` REST 查询接口。
