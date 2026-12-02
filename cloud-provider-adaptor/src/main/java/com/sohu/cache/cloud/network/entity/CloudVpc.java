package com.sohu.cache.cloud.network.entity;

import lombok.Data;

import java.util.Date;

/**
 * cloud_vpc 表实体
 */
@Data
public class CloudVpc {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String vpcId;
    private String vpcName;
    private String cidrBlock;
    private Integer isDefault;
    private String status;
    private Integer managed;
    private String extraJson;
    private Date createTime;
    private Date updateTime;
}
