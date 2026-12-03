package com.sohu.cache.cloud.provider.model;

import lombok.Data;

import java.util.Collection;

/**
 * 归一化云主机查询过滤条件（非空字段按 AND 组合）
 *
 * 例外：instanceIds 与 privateIps 是两个独立的定位维度，云厂商实现按「并集」语义处理
 * （分别按维度查询后合并结果），因为同一批实例的 id 与内网 IP 往往并不落在同一分片里。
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
