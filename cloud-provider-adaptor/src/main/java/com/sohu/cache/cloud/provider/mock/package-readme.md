# `com.sohu.cache.cloud.provider.mock`

内存态模拟云厂商实现（受 `cpa.mock.enabled=true` 控制）。

## 类清单
- `MockCloudProvider` — 实现 `CloudProvider` SPI（`code="mock"`），维护内存态 VPC/子网/云主机，按每次查询推进状态机（`PENDING→STARTING→RUNNING`、`STOPPING→STOPPED`、`TERMINATING→TERMINATED`、`REBOOTING→RUNNING`），供单元测试及无 Docker 环境的 API 形态验证。

## 行为约定
- **幂等语义**：`clientToken` 与实例 ID 一一绑定。同一 token 的重试永远返回同一批实例 ID；若这些实例已被删除并从实例表移除，重试会按原 ID 重建实例记录（与真实 provider 的幂等重试语义一致），绝不会返回已不存在的实例 ID。
- **私网 IP 分配**：按请求子网的 CIDR 分配（`subnet-mock-a`=`192.0.2.0/25`、`subnet-mock-b`=`192.0.2.128/25`），可用主机地址为网络号与广播地址之间的区间；同一个地址不会发放两次，实例重建时复用原地址。
- **重启**：`rebootInstance` 让实例进入 `REBOOTING`，再一次轮询后回到 `RUNNING`；删除是异步的（先 `TERMINATING`，下一次轮询才 `TERMINATED` 并从实例表移除），与真实 provider 的可观测行为一致。
- **销毁参数**：`deleteInstance(releaseDisks, force)` 的两个参数在模拟云里都被忽略（没有独立磁盘，也没有强制语义）。
