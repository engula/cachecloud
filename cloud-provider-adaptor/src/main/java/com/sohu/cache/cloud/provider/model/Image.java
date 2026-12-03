package com.sohu.cache.cloud.provider.model;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 归一化镜像模型
 */
@Data
@NoArgsConstructor
public class Image {
    private String imageId;
    private String imageName;
    private String osType;
    private String osVersion;
    private String arch;
    /**
     * 镜像根设备名（AWS 的 RootDeviceName）；为空表示厂商未上报该属性
     */
    private String rootDeviceName;

    public Image(String imageId, String imageName, String osType, String osVersion, String arch) {
        this(imageId, imageName, osType, osVersion, arch, null);
    }

    public Image(String imageId, String imageName, String osType, String osVersion, String arch, String rootDeviceName) {
        this.imageId = imageId;
        this.imageName = imageName;
        this.osType = osType;
        this.osVersion = osVersion;
        this.arch = arch;
        this.rootDeviceName = rootDeviceName;
    }
}
