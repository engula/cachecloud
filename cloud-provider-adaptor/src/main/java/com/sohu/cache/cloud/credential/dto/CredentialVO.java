package com.sohu.cache.cloud.credential.dto;

import lombok.Data;

import java.util.Date;

/**
 * 云凭证脱敏视图对象（绝不暴露明文密钥、密文或安全令牌）
 */
@Data
public class CredentialVO {
    private Long id;
    private String name;
    private String providerCode;
    private String authType;
    private String baseSource;
    private String accessKeyIdMasked;
    private String roleArnMasked;
    private String externalIdMasked;
    private String roleSessionName;
    private Integer roleSessionDurationSeconds;
    private Date tokenExpiration;
    private boolean expiresSoon;
    private String accountAlias;
    private String identityArn;
    private Date lastVerifyTime;
    private Integer lastVerifyOk;
    private String lastVerifyMessage;
    private Integer status;
    private Date createTime;
    private Date updateTime;
}
