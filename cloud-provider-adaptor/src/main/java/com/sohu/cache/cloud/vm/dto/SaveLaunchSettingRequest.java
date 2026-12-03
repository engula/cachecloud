package com.sohu.cache.cloud.vm.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import lombok.EqualsAndHashCode;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.util.HashSet;
import java.util.Set;

/**
 * 保存运行期默认启动/机型配置请求（PUT /v1/launch-settings）
 *
 * <p>补丁语义：字段未出现在请求体中 ⇒ 保持原值不变；字段显式为 null ⇒ 清空该字段。
 * 因此每个可补丁字段都记录“是否出现在请求体中”，由 setter 写入。</p>
 */
@Data
@EqualsAndHashCode(exclude = "presentFields")
@JsonIgnoreProperties({"presentFields"})
public class SaveLaunchSettingRequest {

    public static final String FIELD_INSTANCE_TYPE = "instanceType";
    public static final String FIELD_IMAGE_ID = "imageId";
    public static final String FIELD_ZONE_ID = "zoneId";
    public static final String FIELD_SUBNET_ID = "subnetId";
    public static final String FIELD_ZONE_PLAN = "zonePlan";
    public static final String FIELD_SYSTEM_DISK_GB = "systemDiskGb";
    public static final String FIELD_DATA_DISK_GB = "dataDiskGb";

    @NotNull(message = "credentialId 不能为空")
    private Long credentialId;

    @NotBlank(message = "regionId 不能为空")
    private String regionId;

    private String roleScope;

    private String instanceType;
    private String imageId;
    private String zoneId;
    private String subnetId;
    private CreateVmRequest.ZonePlan zonePlan;
    private Integer systemDiskGb;
    private Integer dataDiskGb;

    /**
     * 目标 VPC（可选）：默认子网必须属于该 VPC；未配置时回落到 cpa.network.home.vpc-id
     */
    private String vpcId;

    @JsonIgnore
    private final Set<String> presentFields = new HashSet<String>();

    public void setInstanceType(String instanceType) {
        this.instanceType = instanceType;
        this.presentFields.add(FIELD_INSTANCE_TYPE);
    }

    public void setImageId(String imageId) {
        this.imageId = imageId;
        this.presentFields.add(FIELD_IMAGE_ID);
    }

    public void setZoneId(String zoneId) {
        this.zoneId = zoneId;
        this.presentFields.add(FIELD_ZONE_ID);
    }

    public void setSubnetId(String subnetId) {
        this.subnetId = subnetId;
        this.presentFields.add(FIELD_SUBNET_ID);
    }

    public void setZonePlan(CreateVmRequest.ZonePlan zonePlan) {
        this.zonePlan = zonePlan;
        this.presentFields.add(FIELD_ZONE_PLAN);
    }

    public void setSystemDiskGb(Integer systemDiskGb) {
        this.systemDiskGb = systemDiskGb;
        this.presentFields.add(FIELD_SYSTEM_DISK_GB);
    }

    public void setDataDiskGb(Integer dataDiskGb) {
        this.dataDiskGb = dataDiskGb;
        this.presentFields.add(FIELD_DATA_DISK_GB);
    }

    /**
     * 字段是否出现在请求体中（显式 null 也算出现）
     */
    @JsonIgnore
    public boolean isPresent(String field) {
        return presentFields.contains(field);
    }
}
