package com.sohu.cache.web.vo.cloud;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 开通云主机预检预览结果（包含最终解析规格、机房名、可用区分配、估算月价与全部校验问题）
 */
@Data
public class ProvisionPreview {
    private CloudInstanceSpecVO spec;
    private String image;
    private String subnet;
    private String cidr;
    private String roomName;
    private List<EstimateVmResult.ZoneAssignmentVO> zoneAssignments = new ArrayList<EstimateVmResult.ZoneAssignmentVO>();
    private Double projectedMonthlyCost;
    private List<String> problems = new ArrayList<String>();
}
