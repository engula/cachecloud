package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 云可用区视图
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudZoneVO {
    private String zoneId;
    private String name;
    private String regionId;
}
