package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

/**
 * 销毁云主机请求体
 */
@Data
public class DeleteVmRequest {
    private boolean force = false;
    private boolean releaseDisks = true;
}
