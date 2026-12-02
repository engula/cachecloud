package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 子网视图
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudSubnetVO {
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
}
