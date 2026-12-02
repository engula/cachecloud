package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

import java.util.Date;

/**
 * 运行期默认启动/机型配置视图
 */
@Data
public class LaunchSettingVO {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String roleScope;
    private String instanceType;
    private String imageId;
    private String zoneId;
    private String subnetId;
    private CreateVmRequest.ZonePlan zonePlan;
    private Integer systemDiskGb;
    private Integer dataDiskGb;
    private String updatedBy;
    private Date updateTime;
}
