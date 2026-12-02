package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 归一化 VPC 模型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Vpc {
    private String vpcId;
    private String name;
    private String cidrBlock;
    private boolean isDefault;
    private String status;
}
