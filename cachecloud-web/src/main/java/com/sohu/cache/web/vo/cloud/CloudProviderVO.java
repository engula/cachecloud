package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

/**
 * 云厂商能力视图
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudProviderVO {
    private String code;
    private String name;
    private List<String> authTypes;
}
