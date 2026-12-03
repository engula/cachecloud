# `com.sohu.cache.cloud.network`

VPC 与子网的持久化、云端存量同步纳管（`managed=0`）以及异步创建/删除编排（`managed=1`）。

## 类清单
- `entity/CloudVpc`、`entity/CloudSubnet` — 对应 `cloud_vpc` 与 `cloud_subnet` 表。
- `dao/CloudVpcDao`、`dao/CloudSubnetDao` — MyBatis 接口，SQL 位于 `resources/mapper/CloudVpcDao.xml` 与 `CloudSubnetDao.xml`（全部参数化 `#{}`）。
- `dto/*` — 请求与视图对象（`VpcVO`、`SubnetVO`、`CreateVpcRequest`、`CreateSubnetRequest`、`SyncVpcRequest`、`SyncSubnetRequest`、`SyncNetworkResponse`）。
- `NetworkResourceStatus` — `cloud_vpc` / `cloud_subnet` 的状态词汇表（见下）。
- `NetworkService` — 分页查询、云端同步与纳管（保留已有 `managed` 标记）、CIDR 校验、联动 `NetworkGuard` 校验同 VPC、删除前校验 `managed=1` 及子网/活跃云主机引用防护（409 `CONFLICT`），并提供 `loadSubnetsByVpc` 供启动校验优先读库回落云端。
- `VpcController`、`SubnetController` — `/v1/vpcs/**` 与 `/v1/subnets/**` REST 接口（异步创建/删除返回 HTTP 202，查询与同步返回 HTTP 200）。

## 资源归属规则（同步纳管）
`cloud_vpc` / `cloud_subnet` 的唯一键 `uk_vpc` / `uk_subnet` **不含** `credential_id`，一行只能有一个归属。
因此同步（`syncVpcs` / `syncSubnets`）遇到已存在的行时：

- 行归属**当前同步凭证** ⇒ 正常刷新名称、CIDR、状态、可用 IP 数等属性，`credential_id` 保持不变；
- 行归属**其它凭证** ⇒ **不改写归属**（保留原归属凭证），只刷新上述属性，并打 WARN 日志。
  否则用凭证 B 同步会把凭证 A 的行整体抢走：`GET /v1/vpcs?credentialId=A` 变空，且 B 可以删除 A 创建的资源；
- 行没有归属（`credential_id` 为空的历史行）⇒ 由本次同步的凭证接管。

## 状态词汇表
| 状态 | 含义 |
|---|---|
| `Available` | 资源可用 |
| `Pending` | 创建操作进行中（异步创建已落库但尚未确认可用） |
| `Deleting` | 删除操作进行中（已提交厂商删除） |
| `Failed` | 创建操作失败，资源不可用 |

同步规则：`Pending` 与 `Deleting` 属于「操作在途」状态，**不允许**被同步覆盖为 `Available`，
否则数据库会对外宣称一个正在创建或正在销毁的资源是健康的；`Failed` 行若在云端确实存在，
下一次同步会按云端真实状态刷新回 `Available`。
创建类操作失败时（厂商调用失败不会落库行；轮询超时由 `OperationPoller` 标记；提交阶段异常由 `NetworkService` 标记），
对应资源行会被标记为 `Failed`，不会被当作可用资源上报。
