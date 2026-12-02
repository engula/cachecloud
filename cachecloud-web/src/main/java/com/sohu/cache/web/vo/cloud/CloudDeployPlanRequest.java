package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

/**
 * 基于可用区与主从角色亲和性的云主机部署编排请求（integration §5.4）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudDeployPlanRequest {
    /**
     * 拓扑形态：STANDALONE / SENTINEL / CLUSTER
     */
    private String topology;
    private Integer shards;
    private Integer replicasPerShard;
    private String primaryZoneId;
    private List<String> replicaZoneIds;
    private List<String> sentinelZoneIds;
    /**
     * 亲和模式：STRICT_ROLE_ZONE（严格）或 PREFER_ZONE_SPREAD（优先跨区）
     */
    private String affinityMode;
    private Integer memGbPerInstance;
    private Integer cpuPerInstance;
    private Integer useType;
    private List<String> excludeIps;
}
