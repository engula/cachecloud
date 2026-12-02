package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * VPC 视图
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudVpcVO {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String vpcId;
    private String vpcName;
    private String cidrBlock;
    private boolean isDefault;
    private String status;
    private Integer managed;
}
