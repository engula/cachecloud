package com.sohu.cache.cloud.provider;

/**
 * 云凭证认证类型
 */
public enum CredentialAuthType {
    AK_SK,
    STS_TOKEN,
    ASSUME_ROLE,
    RUNTIME_IDENTITY
}
