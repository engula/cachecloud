package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

/**
 * 保存运行期默认启动/机型配置请求（PUT /v1/launch-settings）
 */
@Data
public class SaveLaunchSettingRequest {

    @NotNull(message = "credentialId 不能为空")
    private Long credentialId;

    @NotBlank(message = "regionId 不能为空")
    private String regionId;

    private String roleScope;
    private String instanceType;
    private String imageId;
    private String zoneId;
    private String subnetId;
    private CreateVmRequest.ZonePlan zonePlan;
    private Integer systemDiskGb;
    private Integer dataDiskGb;
}
