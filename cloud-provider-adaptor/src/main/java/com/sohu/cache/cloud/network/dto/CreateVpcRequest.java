package com.sohu.cache.cloud.network.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

/**
 * 创建 VPC 请求
 */
@Data
public class CreateVpcRequest {

    @NotNull(message = "credentialId 不能为空")
    private Long credentialId;

    @NotBlank(message = "regionId 不能为空")
    @Size(max = 64, message = "regionId 长度不能超过 64")
    private String regionId;

    @NotBlank(message = "name 不能为空")
    @Size(max = 128, message = "name 长度不能超过 128")
    private String name;

    @NotBlank(message = "cidrBlock 不能为空")
    @Size(max = 64, message = "cidrBlock 长度不能超过 64")
    private String cidrBlock;

    @Size(max = 256, message = "description 长度不能超过 256")
    private String description;
}
