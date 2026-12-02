package com.sohu.cache.cloud.network.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

/**
 * 创建子网请求
 */
@Data
public class CreateSubnetRequest {

    @NotNull(message = "credentialId 不能为空")
    private Long credentialId;

    @NotBlank(message = "regionId 不能为空")
    @Size(max = 64, message = "regionId 长度不能超过 64")
    private String regionId;

    @NotBlank(message = "zoneId 不能为空")
    @Size(max = 64, message = "zoneId 长度不能超过 64")
    private String zoneId;

    @NotBlank(message = "vpcId 不能为空")
    @Size(max = 64, message = "vpcId 长度不能超过 64")
    private String vpcId;

    @NotBlank(message = "name 不能为空")
    @Size(max = 128, message = "name 长度不能超过 128")
    private String name;

    @NotBlank(message = "cidrBlock 不能为空")
    @Size(max = 64, message = "cidrBlock 长度不能超过 64")
    private String cidrBlock;
}
