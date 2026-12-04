# `com.sohu.cache.web.vo.cloud`

Module: `cachecloud-web` · 云厂商适配器接口的请求与视图对象（DTO/VO）。

## 说明
- `CloudAdaptorResponse` / `CloudPageResult` — 适配器统一响应信封与分页壳。
- 元数据与网络：`CloudProviderVO`、`CloudCredentialVO`（脱敏只读）、`CloudRegionVO`、`CloudZoneVO`、`CloudInstanceSpecVO`、`CloudImageVO`、`CloudVpcVO`、`CloudSubnetVO`。
- 启动配置与估算：`LaunchSettingVO`、`LaunchSettingsBundleVO`、`SaveLaunchSettingRequest`（含可选 `vpcId`：作为目标 VPC 透传给适配器的 `PUT /v1/launch-settings`，用于默认子网位于对等 VPC 时指定校验目标）、`EstimateVmResult`、`ProvisionPreview`。
- 云主机与操作：`CreateCloudVmRequest`、`CreateVmResult`、`CloudVmVO`、`CloudVmRowVO`（联合 `machine_info`）、`CloudOperationVO`、`SyncVmResult`。
- 可用区亲和编排：`CloudDeployPlanRequest`、`CloudDeployPlanVO`。
