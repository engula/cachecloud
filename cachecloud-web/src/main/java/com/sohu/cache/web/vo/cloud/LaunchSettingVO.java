package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.Date;

/**
 * 适配器运行期启动默认参数视图
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class LaunchSettingVO {
    private Long id;
    private Long credentialId;
    private String providerCode;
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
    private String updatedBy;
    private Date updateTime;
}
