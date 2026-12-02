package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 保存运行期启动默认参数请求
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SaveLaunchSettingRequest {
    private Long credentialId;
    private String regionId;
    private String roleScope;
    private String instanceType;
    private String imageId;
    private String zoneId;
    private String subnetId;
    private CreateCloudVmRequest.ZonePlan zonePlan;
    private String zonePlanJson;
    private Integer systemDiskGb;
    private Integer dataDiskGb;
}
