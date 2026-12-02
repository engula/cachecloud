package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 归一化子网模型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Subnet {
    private String subnetId;
    private String vpcId;
    private String zoneId;
    private String name;
    private String cidrBlock;
    private Integer availableIpCount;
}
