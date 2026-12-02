package com.sohu.cache.cloud.provider.model;

import lombok.Data;

/**
 * 归一化实例规格，含可用性、资格标记与可选价格估算
 */
@Data
public class InstanceSpec {
    private String instanceType;
    private int cpu;
    private int memoryMb;
    private int memoryGb;
    private String arch;
    private String family;
    private String category;
    private boolean availableInZone = true;
    private boolean eligible = true;
    private String ineligibleReason;
    private Double hourlyPrice;
    private Double monthlyEstimate;
}
