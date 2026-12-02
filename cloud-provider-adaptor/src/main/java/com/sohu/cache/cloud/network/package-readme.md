# `com.sohu.cache.cloud.network`

VPC 与子网的持久化、云端存量同步纳管（`managed=0`）以及异步创建/删除编排（`managed=1`）。

## 类清单
- `entity/CloudVpc`、`entity/CloudSubnet` — 对应 `cloud_vpc` 与 `cloud_subnet` 表。
- `dao/CloudVpcDao`、`dao/CloudSubnetDao` — MyBatis 接口，SQL 位于 `resources/mapper/CloudVpcDao.xml` 与 `CloudSubnetDao.xml`（全部参数化 `#{}`）。
- `dto/*` — 请求与视图对象（`VpcVO`、`SubnetVO`、`CreateVpcRequest`、`CreateSubnetRequest`、`SyncVpcRequest`、`SyncSubnetRequest`、`SyncNetworkResponse`）。
- `NetworkService` — 分页查询、云端同步与纳管（保留已有 `managed` 标记）、CIDR 校验、联动 `NetworkGuard` 校验同 VPC、删除前校验 `managed=1` 及子网/活跃云主机引用防护（409 `CONFLICT`），并提供 `loadSubnetsByVpc` 供启动校验优先读库回落云端。
- `VpcController`、`SubnetController` — `/v1/vpcs/**` 与 `/v1/subnets/**` REST 接口（异步创建/删除返回 HTTP 202，查询与同步返回 HTTP 200）。
