package com.sohu.cache.cloud.vm.entity;

import lombok.Data;

import java.util.Date;

/**
 * cloud_launch_setting 表实体
 */
@Data
public class CloudLaunchSetting {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String roleScope;
    private String instanceType;
    private String imageId;
    private String zoneId;
    private String subnetId;
    private String zonePlanJson;
    private Integer systemDiskGb;
    private Integer dataDiskGb;
    private String updatedBy;
    private Date createTime;
    private Date updateTime;
}
