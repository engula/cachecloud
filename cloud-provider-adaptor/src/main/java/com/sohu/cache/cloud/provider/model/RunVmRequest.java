package com.sohu.cache.cloud.provider.model;

import lombok.Data;
import lombok.ToString;

import java.util.List;
import java.util.Map;

/**
 * 归一化创建云主机请求（单可用区粒度；toString 排除 userData 以防密码泄露）
 */
@Data
@ToString(exclude = "userData")
public class RunVmRequest {
    private String regionId;
    private String zoneId;
    private String instanceType;
    private String imageId;
    private String vpcId;
    private String subnetId;
    private String securityGroupId;
    private int count = 1;
    private String namePrefix;
    private Integer systemDiskGb;
    private Integer dataDiskGb;
    private boolean assignPublicIp;
    /**
     * 已由 CloudInitUserData.renderBase64 完成 Base64 编码的 #cloud-config 文本；云厂商实现应原样透传，严禁二次编码或打印日志
     */
    private String userData;
    private String sshKeyPairName;
    private String chargeType;
    private String placementRole;
    private String affinityGroup;
    private String osType;
    /**
     * 镜像根设备名（AWS 的 RootDeviceName）；为空时由云厂商实现自行解析
     */
    private String rootDeviceName;
    private List<Long> vmIds;
    private Map<String, String> tags;
}
