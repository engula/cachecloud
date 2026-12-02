package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

/**
 * 适配器 POST /v1/vms/estimate 响应模型
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class EstimateVmResult {
    private CloudInstanceSpecVO spec;
    private List<ZoneAssignmentVO> zoneAssignments;
    private Double projectedMonthlyCost;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ZoneAssignmentVO {
        private int slotIndex;
        private String placementRole;
        private int shardIndex;
        private String zoneId;
        private String subnetId;
    }
}
