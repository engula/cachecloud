package com.sohu.cache.cloud.provider.model;

import com.sohu.cache.cloud.provider.CredentialAuthType;
import lombok.Data;

import java.util.Date;
import java.util.Map;

/**
 * 解密后的内存态凭证：仅在发起云 API 调用前由 CredentialService 构造，toString 对全部敏感字段脱敏
 */
@Data
public class CloudCredential {

    private Long id;
    private String providerCode;
    private CredentialAuthType authType;
    private String accessKeyId;
    private String accessKeySecret;
    private String securityToken;
    private Date tokenExpiration;
    private String roleArn;
    private String roleSessionName;
    private String externalId;
    private Integer roleSessionDurationSeconds;
    private String sessionPolicyJson;
    private boolean baseFromRuntime;
    private Map<String, Object> extra;

    @Override
    public String toString() {
        return "CloudCredential{id=" + id
                + ", providerCode='" + providerCode + '\''
                + ", authType=" + authType
                + ", accessKeyId='****'"
                + ", accessKeySecret='****'"
                + ", securityToken='****'"
                + ", baseFromRuntime=" + baseFromRuntime
                + '}';
    }
}
