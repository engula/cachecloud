package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.Date;

/**
 * 适配器返回的云主机视图对象
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudVmVO {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String zoneId;
    private String instanceId;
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
    private Date createTime;
    private Date updateTime;
}
