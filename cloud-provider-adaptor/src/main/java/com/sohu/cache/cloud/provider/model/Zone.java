package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 归一化可用区模型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Zone {
    private String zoneId;
    private String zoneName;
    private String regionId;
}
