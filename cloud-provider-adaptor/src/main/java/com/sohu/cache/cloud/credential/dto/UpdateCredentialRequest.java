package com.sohu.cache.cloud.credential.dto;

import lombok.Data;
import lombok.ToString;

import javax.validation.constraints.Size;
import java.util.Date;

/**
 * 更新云凭证请求（全部字段可选；密钥字段为 null 时保持原密文不变；toString 排除敏感字段）
 */
@Data
@ToString(exclude = {"accessKeyId", "accessKeySecret", "securityToken", "externalId", "sessionPolicy"})
public class UpdateCredentialRequest {

    @Size(max = 64, message = "凭证名称长度不能超过64")
    private String name;

    private String accessKeyId;
    private String accessKeySecret;
    private String securityToken;
    private Date tokenExpiration;
    private String roleArn;
    private String roleSessionName;
    private String externalId;
    private Integer roleSessionDurationSeconds;
    private String sessionPolicy;
    private String baseSource;
    private String accountAlias;
    private String extraJson;
    private Integer status;
}
