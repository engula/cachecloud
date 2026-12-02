package com.sohu.cache.cloud.network.entity;

import lombok.Data;

import java.util.Date;

/**
 * cloud_subnet 表实体
 */
@Data
public class CloudSubnet {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String zoneId;
    private String vpcId;
    private String subnetId;
    private String subnetName;
    private String cidrBlock;
    private Integer availableIpCount;
    private String status;
    private Integer managed;
    private String extraJson;
    private Date createTime;
    private Date updateTime;
}
