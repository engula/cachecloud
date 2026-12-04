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

    @Size(max = 512, message = "roleArn 长度不能超过512")
    private String roleArn;

    @Size(max = 64, message = "roleSessionName 长度不能超过64")
    private String roleSessionName;

    @Size(max = 256, message = "externalId 长度不能超过256")
    private String externalId;

    private Integer roleSessionDurationSeconds;

    @Size(max = 2048, message = "sessionPolicy 长度不能超过2048")
    private String sessionPolicy;

    @Size(max = 16, message = "baseSource 长度不能超过16")
    private String baseSource;

    @Size(max = 128, message = "accountAlias 长度不能超过128")
    private String accountAlias;

    @Size(max = 2048, message = "extraJson 长度不能超过2048")
    private String extraJson;

    private Integer status;
}
