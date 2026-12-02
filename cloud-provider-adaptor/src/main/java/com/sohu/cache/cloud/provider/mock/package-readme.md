# `com.sohu.cache.cloud.provider.mock`

内存态模拟云厂商实现（受 `cpa.mock.enabled=true` 控制）。

## 类清单
- `MockCloudProvider` — 实现 `CloudProvider` SPI（`code="mock"`），维护内存态 VPC/子网/云主机，按每次查询推进状态机（`PENDING→STARTING→RUNNING`、`STOPPING→STOPPED`、`TERMINATING→TERMINATED`），分配 `192.0.2.x` 测试私网 IP，供单元测试及无 Docker 环境的 API 形态验证。
