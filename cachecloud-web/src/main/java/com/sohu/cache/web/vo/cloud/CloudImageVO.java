package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 云镜像视图
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudImageVO {
    private String imageId;
    private String name;
    private String osType;
    private String arch;
}
