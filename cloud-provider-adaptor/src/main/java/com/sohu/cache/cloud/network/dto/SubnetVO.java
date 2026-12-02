package com.sohu.cache.cloud.network.dto;

import com.sohu.cache.cloud.network.entity.CloudSubnet;
import lombok.Data;

import java.util.Date;

/**
 * 子网对外视图对象
 */
@Data
public class SubnetVO {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String zoneId;
    private String vpcId;
    private String subnetId;
    private String subnetName;
    private String cidrBlock;
    private Integer availableIpCount;
    private String status;
    private Integer managed;
    private Date createTime;
    private Date updateTime;

    public static SubnetVO from(CloudSubnet e) {
        if (e == null) {
            return null;
        }
        SubnetVO vo = new SubnetVO();
        vo.setId(e.getId());
        vo.setCredentialId(e.getCredentialId());
        vo.setProviderCode(e.getProviderCode());
        vo.setRegionId(e.getRegionId());
        vo.setZoneId(e.getZoneId());
        vo.setVpcId(e.getVpcId());
        vo.setSubnetId(e.getSubnetId());
        vo.setSubnetName(e.getSubnetName());
        vo.setCidrBlock(e.getCidrBlock());
        vo.setAvailableIpCount(e.getAvailableIpCount());
        vo.setStatus(e.getStatus());
        vo.setManaged(e.getManaged());
        vo.setCreateTime(e.getCreateTime());
        vo.setUpdateTime(e.getUpdateTime());
        return vo;
    }
}
