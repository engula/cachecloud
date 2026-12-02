package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

/**
 * 创建云主机返回结果（映射适配器 202 Operation 响应中的 id 与 vmIds）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CreateVmResult {
    @JsonProperty("id")
    private Long operationId;
    private String status;
    private String action;
    private List<Long> vmIds;
}
