package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.util.Map;

/**
 * 创建云主机 / 规格估算请求（严禁携带任何 SSH 私钥或密码）
 */
@Data
public class CreateVmRequest {

    @NotNull(message = "credentialId 不能为空")
    private Long credentialId;

    @NotBlank(message = "regionId 不能为空")
    private String regionId;

    private String zoneId;

    @NotBlank(message = "vpcId 不能为空")
    private String vpcId;

    private String subnetId;
    private String securityGroupId;
    private String instanceType;
    private String imageId;
    private Integer count;
    private String namePrefix;
    private String chargeType;
    private Integer systemDiskGb;
    private Integer dataDiskGb;
    private Boolean assignPublicIp;
    private String sshMode;
    private String osType;
    private String placementRole;
    private String affinityGroup;
    private Map<String, String> tags;
}
