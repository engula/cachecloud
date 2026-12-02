package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 云实例规格目录视图（含准入状态与估算月价）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudInstanceSpecVO {
    private String instanceType;
    private int cpu;
    private int memoryMb;
    private int memoryGb;
    private String arch;
    private String family;
    private String category;
    private boolean availableInZone;
    private boolean eligible;
    private String ineligibleReason;
    private Double hourlyPrice;
    private Double monthlyEstimate;
}
