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
    /** 目标 VPC（可选）：适配器保存时校验默认子网是否属于该 VPC，未指定时由适配器回落到主 VPC 配置 */
    private String vpcId;
}
