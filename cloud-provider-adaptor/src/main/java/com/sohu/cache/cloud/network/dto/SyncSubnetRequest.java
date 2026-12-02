package com.sohu.cache.cloud.network.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

/**
 * 同步子网请求
 */
@Data
public class SyncSubnetRequest {

    @NotNull(message = "credentialId 不能为空")
    private Long credentialId;

    @NotBlank(message = "regionId 不能为空")
    private String regionId;

    private String vpcId;
}
