package com.sohu.cache.cloud.vm.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 同步云主机状态统计结果
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SyncVmResponse {
    private int synced;
    private int adopted;
    private int terminated;
}
