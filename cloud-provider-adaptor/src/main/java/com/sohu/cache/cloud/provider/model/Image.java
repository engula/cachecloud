package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 归一化镜像模型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Image {
    private String imageId;
    private String imageName;
    private String osType;
    private String osVersion;
    private String arch;
}
