# `com.sohu.cache.cloud.provider.model`

厂商无关的归一化领域模型，用于 `CloudProvider` SPI 边界，不暴露任何云厂商 SDK 类型。

## 类清单
- `CloudCredential` — 解密后的内存态凭证 DTO（`toString()` 隐藏全部密钥字段）。
- `Region`、`Zone`、`InstanceSpec`、`Image` — 目录元数据模型；`Image.rootDeviceName` 承载 AMI 自带的根设备名（AWS `RootDeviceName`），为空表示厂商未上报。
- `Vpc`、`Subnet`、`SecurityGroupSpec`、`SshKeyPairRef` — 网络与引导模型；`SecurityGroupSpec.intraCidrs` 是**本次部署涉及的全部子网 CIDR 列表**（多可用区/多子网时每个子网各生成一条组内互访规则，单子网时只有一个元素）。
- `VmStatus`、`VmInstance`、`RunVmRequest`（`toString()` 排除 `userData`）、`VmFilter` — 云主机模型；`RunVmRequest.rootDeviceName` 允许调用方透传镜像根设备名（为空时由云厂商实现自行解析）。
  - `VmFilter.action` 是可选的**动作上下文**（`OperationAction`）：调用方告知云厂商「这些实例正处于某种操作中」，用于消歧云厂商无法区分的状态（GCE/Aliyun 把「正在销毁」报成 `STOPPING`，只有带上 `DELETE_VM` 才映射为 `TERMINATING`）；动作未知时保持 `null` 并走默认映射。
