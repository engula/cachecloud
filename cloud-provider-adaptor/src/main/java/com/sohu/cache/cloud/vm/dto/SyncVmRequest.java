package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

/**
 * 同步云主机状态请求体
 */
@Data
public class SyncVmRequest {

    @NotNull(message = "credentialId 不能为空")
    private Long credentialId;

    @NotBlank(message = "regionId 不能为空")
    private String regionId;

    private String vpcId;
}
