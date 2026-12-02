package com.sohu.cache.cloud.provider.aliyun;

import com.aliyun.credentials.models.Config;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.springframework.stereotype.Component;

/**
 * 阿里云 OpenAPI SDK v2 客户端工厂（§3.8）：
 * 按凭证认证模式构造 credentials-java Client，并通过 CredentialClientRegistry 按 (credentialId, secretKeyHash, scope) 缓存 ECS/VPC/STS 客户端。
 */
@Component
public class AliyunClientFactory {

    public static final String DEFAULT_REGION = "cn-hangzhou";
    static final String STS_ENDPOINT = "sts.aliyuncs.com";
    private static final String DEFAULT_ROLE_SESSION_NAME = "cachecloud-provider-adaptor";
    private static final int DEFAULT_ROLE_DURATION_SECONDS = 3600;

    private final CredentialClientRegistry clientRegistry;
    private final CpaProperties properties;

    public AliyunClientFactory(CredentialClientRegistry clientRegistry, CpaProperties properties) {
        this.clientRegistry = clientRegistry;
        this.properties = properties == null ? new CpaProperties() : properties;
    }

    public com.aliyun.ecs20140526.Client ecsClient(CloudCredential credential, String regionId) {
        requireCredential(credential);
        String effectiveRegion = isBlank(regionId) ? DEFAULT_REGION : regionId.trim();
        if (credential.getId() == null) {
            return createEcsClient(credential, effectiveRegion);
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aliyun-ecs:" + effectiveRegion,
                com.aliyun.ecs20140526.Client.class, () -> createEcsClient(credential, effectiveRegion));
    }

    public com.aliyun.vpc20160428.Client vpcClient(CloudCredential credential, String regionId) {
        requireCredential(credential);
        String effectiveRegion = isBlank(regionId) ? DEFAULT_REGION : regionId.trim();
        if (credential.getId() == null) {
            return createVpcClient(credential, effectiveRegion);
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aliyun-vpc:" + effectiveRegion,
                com.aliyun.vpc20160428.Client.class, () -> createVpcClient(credential, effectiveRegion));
    }

    public com.aliyun.sts20150401.Client stsClient(CloudCredential credential) {
        requireCredential(credential);
        if (credential.getId() == null) {
            return createStsClient(credential);
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aliyun-sts",
                com.aliyun.sts20150401.Client.class, () -> createStsClient(credential));
    }

    com.aliyun.credentials.Client credentialClient(CloudCredential credential) {
        requireCredential(credential);
        if (credential.getId() == null) {
            return createCredentialClient(credential);
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aliyun-cred",
                com.aliyun.credentials.Client.class, () -> createCredentialClient(credential));
    }

    private static void requireCredential(CloudCredential credential) {
        if (credential == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云凭证不能为空");
        }
    }

    /**
     * 依据认证模式构造 credentials-java Config；RUNTIME_IDENTITY 返回 null 以启用默认链 new Client()
     */
    Config buildCredentialConfig(CloudCredential credential) {
        if (credential == null || credential.getAuthType() == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云凭证认证模式不能为空");
        }
        CredentialAuthType authType = credential.getAuthType();
        if (authType == CredentialAuthType.RUNTIME_IDENTITY) {
            return null;
        }
        Config config = new Config();
        int timeoutMs = resolveTimeoutMs();
        config.setConnectTimeout(timeoutMs);
        config.setTimeout(timeoutMs);

        if (authType == CredentialAuthType.AK_SK) {
            if (isBlank(credential.getAccessKeyId()) || isBlank(credential.getAccessKeySecret())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云 AK_SK 凭证缺少 accessKeyId 或 accessKeySecret");
            }
            config.setType("access_key");
            config.setAccessKeyId(credential.getAccessKeyId().trim());
            config.setAccessKeySecret(credential.getAccessKeySecret().trim());
            return config;
        }
        if (authType == CredentialAuthType.STS_TOKEN) {
            if (isBlank(credential.getAccessKeyId())
                    || isBlank(credential.getAccessKeySecret())
                    || isBlank(credential.getSecurityToken())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云 STS_TOKEN 凭证缺少 accessKeyId、accessKeySecret 或 securityToken");
            }
            config.setType("sts");
            config.setAccessKeyId(credential.getAccessKeyId().trim());
            config.setAccessKeySecret(credential.getAccessKeySecret().trim());
            config.setSecurityToken(credential.getSecurityToken().trim());
            return config;
        }
        if (authType == CredentialAuthType.ASSUME_ROLE) {
            if (credential.isBaseFromRuntime()) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "阿里云 ASSUME_ROLE 暂不支持 baseSource=RUNTIME，请使用 baseSource=STORED 并提供基础 AK/SK");
            }
            if (isBlank(credential.getAccessKeyId())
                    || isBlank(credential.getAccessKeySecret())
                    || isBlank(credential.getRoleArn())) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "阿里云 ASSUME_ROLE 凭证必须提供基础 accessKeyId、accessKeySecret 及 roleArn");
            }
            config.setType("ram_role_arn");
            config.setAccessKeyId(credential.getAccessKeyId().trim());
            config.setAccessKeySecret(credential.getAccessKeySecret().trim());
            config.setRoleArn(credential.getRoleArn().trim());
            config.setRoleSessionName(isBlank(credential.getRoleSessionName())
                    ? DEFAULT_ROLE_SESSION_NAME
                    : credential.getRoleSessionName().trim());
            if (!isBlank(credential.getExternalId())) {
                config.setExternalId(credential.getExternalId().trim());
            }
            if (!isBlank(credential.getSessionPolicyJson())) {
                config.setPolicy(credential.getSessionPolicyJson().trim());
            }
            int defaultDuration = properties.getCredential().getDefaultRoleDurationSeconds() > 0
                    ? properties.getCredential().getDefaultRoleDurationSeconds()
                    : DEFAULT_ROLE_DURATION_SECONDS;
            int duration = credential.getRoleSessionDurationSeconds() == null
                    ? defaultDuration
                    : credential.getRoleSessionDurationSeconds();
            config.setRoleSessionExpiration(duration);
            return config;
        }
        throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云不支持的认证模式: " + authType);
    }

    com.aliyun.teaopenapi.models.Config buildOpenApiConfig(com.aliyun.credentials.Client credClient,
                                                           String regionId,
                                                           String explicitEndpoint) {
        int timeoutMs = resolveTimeoutMs();
        com.aliyun.teaopenapi.models.Config cfg = new com.aliyun.teaopenapi.models.Config()
                .setCredential(credClient)
                .setConnectTimeout(timeoutMs)
                .setReadTimeout(timeoutMs);
        if (!isBlank(regionId)) {
            cfg.setRegionId(regionId.trim());
        }
        if (!isBlank(explicitEndpoint)) {
            cfg.setEndpoint(explicitEndpoint.trim());
        }
        return cfg;
    }

    private com.aliyun.credentials.Client createCredentialClient(CloudCredential credential) {
        Config config = buildCredentialConfig(credential);
        try {
            return config == null
                    ? new com.aliyun.credentials.Client()
                    : new com.aliyun.credentials.Client(config);
        } catch (Exception ex) {
            throw new ProviderException("aliyun", "CredentialInitError",
                    "初始化阿里云凭证客户端失败: " + ex.getMessage(), null, false, ex);
        }
    }

    private com.aliyun.ecs20140526.Client createEcsClient(CloudCredential credential, String regionId) {
        try {
            com.aliyun.teaopenapi.models.Config cfg = buildOpenApiConfig(credentialClient(credential), regionId, null);
            return new com.aliyun.ecs20140526.Client(cfg);
        } catch (CpaException ex) {
            throw ex;
        } catch (ProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ProviderException("aliyun", "ClientInitError",
                    "初始化阿里云 ECS 客户端失败: " + ex.getMessage(), null, false, ex);
        }
    }

    private com.aliyun.vpc20160428.Client createVpcClient(CloudCredential credential, String regionId) {
        try {
            com.aliyun.teaopenapi.models.Config cfg = buildOpenApiConfig(credentialClient(credential), regionId, null);
            return new com.aliyun.vpc20160428.Client(cfg);
        } catch (CpaException ex) {
            throw ex;
        } catch (ProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ProviderException("aliyun", "ClientInitError",
                    "初始化阿里云 VPC 客户端失败: " + ex.getMessage(), null, false, ex);
        }
    }

    private com.aliyun.sts20150401.Client createStsClient(CloudCredential credential) {
        try {
            com.aliyun.teaopenapi.models.Config cfg = buildOpenApiConfig(
                    credentialClient(credential), DEFAULT_REGION, STS_ENDPOINT);
            return new com.aliyun.sts20150401.Client(cfg);
        } catch (CpaException ex) {
            throw ex;
        } catch (ProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ProviderException("aliyun", "ClientInitError",
                    "初始化阿里云 STS 客户端失败: " + ex.getMessage(), null, false, ex);
        }
    }

    private int resolveTimeoutMs() {
        int configured = properties.getProvider().getDefaultTimeoutMs();
        return configured > 0 ? configured : 20000;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
