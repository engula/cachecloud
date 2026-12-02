package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;

/**
 * 主机池注册状态回写请求（REGISTERED / REMOVED）
 */
@Data
public class HostPoolStatusRequest {

    @NotBlank(message = "status 不能为空")
    private String status;
}
