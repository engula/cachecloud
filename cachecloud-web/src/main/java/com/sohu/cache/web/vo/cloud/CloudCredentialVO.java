package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.Date;

/**
 * 脱敏后的云凭证视图（绝不含密钥明文）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudCredentialVO {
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
