package com.sohu.cache.cloud.credential.dto;

import lombok.Data;
import lombok.ToString;

import java.util.List;
import java.util.Map;

/**
 * ASSUME_ROLE 跨账号信任策略与最小权限策略模板（供目标云账号管理员配置角色）
 */
@Data
@ToString(exclude = "externalId")
public class AssumeRoleTemplateVO {
    private String providerCode;
    private String roleArn;
    private String externalId;
    private Map<String, Object> trustPolicy;
    private Map<String, Object> permissionPolicy;
    private List<String> commands;
}
