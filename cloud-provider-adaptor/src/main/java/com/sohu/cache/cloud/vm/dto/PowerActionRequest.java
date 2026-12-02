package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

/**
 * 关机/重启等电源动作请求体
 */
@Data
public class PowerActionRequest {
    private boolean force = false;
}
