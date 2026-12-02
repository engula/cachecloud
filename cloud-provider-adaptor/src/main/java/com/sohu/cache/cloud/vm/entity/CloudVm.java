package com.sohu.cache.cloud.vm.entity;

import lombok.Data;

import java.util.Date;

/**
 * cloud_vm 表持久化实体
 */
@Data
public class CloudVm {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String zoneId;
    private String instanceId;
    private Long createOperationId;
    private String instanceName;
    private String instanceType;
    private String imageId;
    private String vpcId;
    private String subnetId;
    private String privateIp;
    private String publicIp;
    private String status;
    private String targetStatus;
    private String chargeType;
    private Integer cpu;
    private Integer memoryGb;
    private Integer diskGb;
    private String osType;
    private String placementRole;
    private String hostPoolStatus;
    private Integer managed;
    private String extraJson;
    private Date createTime;
    private Date updateTime;
}
