package com.sohu.cache.cloud.network.dto;

import com.sohu.cache.cloud.network.entity.CloudVpc;
import lombok.Data;

import java.util.Date;

/**
 * VPC 对外视图对象
 */
@Data
public class VpcVO {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String vpcId;
    private String vpcName;
    private String cidrBlock;
    private Integer isDefault;
    private String status;
    private Integer managed;
    private Date createTime;
    private Date updateTime;

    public static VpcVO from(CloudVpc e) {
        if (e == null) {
            return null;
        }
        VpcVO vo = new VpcVO();
        vo.setId(e.getId());
        vo.setCredentialId(e.getCredentialId());
        vo.setProviderCode(e.getProviderCode());
        vo.setRegionId(e.getRegionId());
        vo.setVpcId(e.getVpcId());
        vo.setVpcName(e.getVpcName());
        vo.setCidrBlock(e.getCidrBlock());
        vo.setIsDefault(e.getIsDefault());
        vo.setStatus(e.getStatus());
        vo.setManaged(e.getManaged());
        vo.setCreateTime(e.getCreateTime());
        vo.setUpdateTime(e.getUpdateTime());
        return vo;
    }
}
