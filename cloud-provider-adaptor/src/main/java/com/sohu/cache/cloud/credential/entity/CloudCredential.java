package com.sohu.cache.cloud.credential.entity;

import lombok.Data;
import lombok.ToString;

import java.util.Date;

/**
 * cloud_credential 表持久化实体（敏感列存储 AES-256-GCM 密文，toString 排除全部敏感字段）
 */
@Data
@ToString(exclude = {"accessKeyId", "accessKeySecret", "securityToken", "externalId", "sessionPolicyJson"})
public class CloudCredential {

    private Long id;
    private String name;
    private String providerCode;
    private String authType;
    private String accessKeyId;
    private String accessKeySecret;
    private String securityToken;
    private Date tokenExpiration;
    private String roleArn;
    private String roleSessionName;
    private String externalId;
    private Integer roleSessionDurationSeconds;
    private String sessionPolicyJson;
    private String baseSource;
    private String secretFingerprint;
    private String accountAlias;
    private String identityArn;
    private String extraJson;
    private Integer status;
    private Date lastVerifyTime;
    private Integer lastVerifyOk;
    private String lastVerifyMessage;
    private Date createTime;
    private Date updateTime;
}
