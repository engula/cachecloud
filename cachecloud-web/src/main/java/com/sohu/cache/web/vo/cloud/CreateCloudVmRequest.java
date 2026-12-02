package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 创建 / 预检云主机请求（不含任何密钥材料）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CreateCloudVmRequest {
    private Long credentialId;
    private String regionId;
    private String zoneId;
    private String vpcId;
    private String subnetId;
    private List<ZoneSubnet> zoneSubnets;
    private ZonePlan zonePlan;
    private String placementRole;
    private String affinityGroup;
    private String instanceType;
    private String imageId;
    private String securityGroupId;
    private Integer count;
    private String namePrefix;
    private String chargeType;
    private Integer systemDiskGb;
    private Integer dataDiskGb;
    private Boolean assignPublicIp;
    private String sshMode;
    private String osType;
    private Integer useType;
    private Map<String, String> tags;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ZoneSubnet {
        private String zoneId;
        private String subnetId;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ZonePlan {
        private String primaryZoneId;
        private String primarySubnetId;
        private List<String> replicaZoneIds;
        private List<String> replicaSubnetIds;
        private Integer replicasPerPrimary;
        private String affinityMode;
    }
}
