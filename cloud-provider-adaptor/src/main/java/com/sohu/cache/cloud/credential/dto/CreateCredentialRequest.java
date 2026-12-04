package com.sohu.cache.cloud.credential.dto;

import com.sohu.cache.cloud.provider.CredentialAuthType;
import lombok.Data;
import lombok.ToString;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.util.Date;

/**
 * 创建云凭证请求（toString 排除全部敏感字段，严禁日志打印明文密钥）
 */
@Data
@ToString(exclude = {"accessKeyId", "accessKeySecret", "securityToken", "externalId", "sessionPolicy"})
public class CreateCredentialRequest {

    @NotBlank(message = "凭证名称不能为空")
    @Size(max = 64, message = "凭证名称长度不能超过64")
    private String name;

    @NotBlank(message = "云厂商编码不能为空")
    @Size(max = 32, message = "云厂商编码长度不能超过32")
    private String providerCode;

    @NotNull(message = "认证类型不能为空")
    private CredentialAuthType authType;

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
}
