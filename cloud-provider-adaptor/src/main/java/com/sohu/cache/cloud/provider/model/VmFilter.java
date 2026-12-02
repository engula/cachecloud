package com.sohu.cache.cloud.provider.model;

import lombok.Data;

import java.util.Collection;

/**
 * 归一化云主机查询过滤条件（非空字段按 AND 组合）
 */
@Data
public class VmFilter {
    private Collection<String> instanceIds;
    private Collection<String> privateIps;
    private String vpcId;
    private String subnetId;
    private String zoneId;
    private String placementRole;
}
