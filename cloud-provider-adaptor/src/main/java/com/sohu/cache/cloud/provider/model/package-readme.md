# `com.sohu.cache.cloud.provider.model`

厂商无关的归一化领域模型，用于 `CloudProvider` SPI 边界，不暴露任何云厂商 SDK 类型。

## 类清单
- `CloudCredential` — 解密后的内存态凭证 DTO（`toString()` 隐藏全部密钥字段）。
- `Region`、`Zone`、`InstanceSpec`、`Image` — 目录元数据模型。
- `Vpc`、`Subnet`、`SecurityGroupSpec`、`SshKeyPairRef` — 网络与引导模型。
- `VmStatus`、`VmInstance`、`RunVmRequest`（`toString()` 排除 `userData`）、`VmFilter` — 云主机模型。
