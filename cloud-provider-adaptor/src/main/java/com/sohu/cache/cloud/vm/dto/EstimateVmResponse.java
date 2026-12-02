package com.sohu.cache.cloud.vm.dto;

import com.sohu.cache.cloud.provider.model.InstanceSpec;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 创建云主机估算与校验响应（无副作用）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EstimateVmResponse {

    private InstanceSpec spec;
    private List<ZoneAssignment> zoneAssignments;
    private Double projectedMonthlyCost;
    private List<String> warnings;

    public EstimateVmResponse(InstanceSpec spec,
                              List<ZoneAssignment> zoneAssignments,
                              Double projectedMonthlyCost) {
        this(spec, zoneAssignments, projectedMonthlyCost, Collections.<String>emptyList());
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ZoneAssignment {
        private int slotIndex;
        private String placementRole;
        private int shardIndex;
        private String zoneId;
        private String subnetId;
    }
}
