package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * cloud-provider-adaptor 统一响应信封反序列化模型
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudAdaptorResponse<T> {
    private boolean success;
    private String code;
    private String message;
    private T data;
    private String requestId;
}
