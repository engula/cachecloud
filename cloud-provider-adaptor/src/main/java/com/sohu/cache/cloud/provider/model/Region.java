package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 归一化区域模型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Region {
    private String regionId;
    private String regionName;
}
