package com.sohu.cache.cloud.network.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * VPC/子网同步结果统计
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SyncNetworkResponse {
    private int synced;
    private int adopted;
}
