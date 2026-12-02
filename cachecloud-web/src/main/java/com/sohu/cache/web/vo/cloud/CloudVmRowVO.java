package com.sohu.cache.web.vo.cloud;

import lombok.Data;

/**
 * 云主机与 CacheCloud 主机池（machine_info）按内网 IP 关联后的联合视图
 */
@Data
public class CloudVmRowVO {
    private CloudVmVO vm;
    private boolean registered;
    private Long machineId;
    private Integer available;
    private int instanceCount;
    private String roomName;
    private String placementRole;
}
