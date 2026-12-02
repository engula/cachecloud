package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 云区域视图
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudRegionVO {
    private String regionId;
    private String name;
}
