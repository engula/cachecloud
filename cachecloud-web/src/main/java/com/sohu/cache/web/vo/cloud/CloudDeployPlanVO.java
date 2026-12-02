package com.sohu.cache.web.vo.cloud;

import com.sohu.cache.entity.DeployInfo;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于可用区与主从角色亲和性的部署编排结果
 */
@Data
public class CloudDeployPlanVO {
    private List<DeployInfo> deployInfoList = new ArrayList<DeployInfo>();
    private List<Shortfall> shortfalls = new ArrayList<Shortfall>();
    private List<String> warnings = new ArrayList<String>();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Shortfall {
        private String zoneId;
        private String placementRole;
        private int required;
        private int available;
        private int missing;
        private String message;
    }
}
