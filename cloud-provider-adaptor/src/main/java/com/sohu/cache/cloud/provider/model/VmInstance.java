package com.sohu.cache.cloud.provider.model;

import lombok.Data;

import java.util.Map;

/**
 * 归一化云主机实例模型
 */
@Data
public class VmInstance {
    private String instanceId;
    private String name;
    private String instanceType;
    private String imageId;
    private String vpcId;
    private String subnetId;
    private String zoneId;
    private String privateIp;
    private String publicIp;
    private VmStatus status;
    private Integer cpu;
    private Integer memoryGb;
    private Integer diskGb;
    private String osType;
    private String chargeType;
    private String placementRole;
    private Map<String, String> tags;
}
