# `com.sohu.cache.cloud.vm`

云主机生命周期管理、SSH 密钥对导入、启动引导编排与端口探活。

## 类清单
- `entity/CloudVm`、`dao/CloudVmDao` — 对应 `cloud_vm` 表，SQL 位于 `resources/mapper/CloudVmDao.xml`。
- `dto/*` — 请求与视图对象（`CreateVmRequest`、`VmVO`、`PowerActionRequest`、`DeleteVmRequest`、`HostPoolStatusRequest`、`SyncVmRequest`、`SyncVmResponse`、`EstimateVmResponse`）。
- `SshProbe` — TCP 22 端口可达性探测（`mock` 厂商直接短路返回 `true`）。
- `SshKeyPairService` — 按 `(credentialId, regionId, keyPairName, 公钥指纹)` 幂等导入并缓存 SSH 密钥对，日志仅输出指纹。
- `VmBootstrapService` — 幂等确保默认安全组、委托密钥对服务、按白名单字段构建无敏感信息的 `request_json`。
- `VmService` — 创建与校验、估算、分页/详情/按 IP 查询、同步与纳管、开机/关机/重启/销毁（含 `REGISTERED` 与非托管保护）及主机池状态回写。
- `VmController` — `/v1/vms/**` REST 接口（异步动作返回 202，查询与回写返回 200）。
