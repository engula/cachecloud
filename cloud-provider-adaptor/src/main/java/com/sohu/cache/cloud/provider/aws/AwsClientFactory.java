package com.sohu.cache.cloud.provider.aws;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleCredentialsProvider;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;

import java.time.Duration;

/**
 * AWS SDK v2 客户端工厂（§3.9）：
 * 支持 AK_SK、STS_TOKEN、ASSUME_ROLE（含 baseSource=STORED 与 RUNTIME 跨账号自动刷新）及 RUNTIME_IDENTITY；
 * 所有 Ec2Client、StsClient 与 StsAssumeRoleCredentialsProvider 均由 CredentialClientRegistry 缓存并在驱逐/轮换/停机时自动关闭。
 */
@Component
public class AwsClientFactory {

    private static final String DEFAULT_REGION = "us-east-1";
    private static final String DEFAULT_ROLE_SESSION_NAME = "cachecloud-provider-adaptor";
    private static final int DEFAULT_ROLE_DURATION_SECONDS = 3600;

    private final CredentialClientRegistry clientRegistry;
    private final CpaProperties properties;

    public AwsClientFactory(CredentialClientRegistry clientRegistry, CpaProperties properties) {
        this.clientRegistry = clientRegistry;
        this.properties = properties == null ? new CpaProperties() : properties;
    }

    public Ec2Client ec2Client(CloudCredential credential, String regionId) {
        requireCredential(credential);
        String effectiveRegion = isBlank(regionId) ? defaultRegion() : regionId.trim();
        if (credential.getId() == null) {
            return createEc2Client(buildCredentialsProvider(credential, null, false), effectiveRegion);
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aws-ec2:" + effectiveRegion,
                Ec2Client.class, () -> createEc2Client(credentialsProvider(credential), effectiveRegion));
    }

    public StsClient stsClient(CloudCredential credential) {
        requireCredential(credential);
        if (credential.getId() == null) {
            return createStsClient(buildCredentialsProvider(credential, null, false));
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aws-sts",
                StsClient.class, () -> createStsClient(credentialsProvider(credential)));
    }

    /**
     * 打开 STS 客户端句柄：
     * - 已持久化的凭证（id != null）：复用 CredentialClientRegistry 缓存，close() 为空操作；
     * - 临时凭证（id == null，如创建前预校验）：close() 一并关闭外层 StsClient、StsAssumeRoleCredentialsProvider 与底层 baseSts，防止线程/连接泄漏。
     */
    public StsClientHandle openStsClient(CloudCredential credential) {
        requireCredential(credential);
        if (credential.getId() != null) {
            return new StsClientHandle(stsClient(credential), null, null, false);
        }
        StsClient baseSts = null;
        if (credential.getAuthType() == CredentialAuthType.ASSUME_ROLE) {
            baseSts = createBaseStsClient(credential);
        }
        AwsCredentialsProvider provider = null;
        StsClient sts = null;
        try {
            provider = buildCredentialsProvider(credential, baseSts, false);
            sts = createStsClient(provider);
            return new StsClientHandle(sts, provider, baseSts, true);
        } catch (RuntimeException ex) {
            closeQuietly(sts);
            if (provider instanceof AutoCloseable) {
                closeQuietly((AutoCloseable) provider);
            }
            closeQuietly(baseSts);
            throw ex;
        }
    }

    AwsCredentialsProvider credentialsProvider(CloudCredential credential) {
        requireCredential(credential);
        if (credential.getId() == null) {
            return buildCredentialsProvider(credential, null, false);
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aws-cred-provider",
                AwsCredentialsProvider.class, () -> {
                    StsClient baseSts = null;
                    if (credential.getAuthType() == CredentialAuthType.ASSUME_ROLE) {
                        baseSts = baseStsClient(credential);
                    }
                    return buildCredentialsProvider(credential, baseSts, true);
                });
    }

    /**
     * 按认证模式构造 AWS CredentialsProvider（包内可见便于单元测试验证不触发外网）
     */
    AwsCredentialsProvider buildCredentialsProvider(CloudCredential credential, StsClient cachedBaseSts) {
        return buildCredentialsProvider(credential, cachedBaseSts, cachedBaseSts != null);
    }

    private AwsCredentialsProvider buildCredentialsProvider(CloudCredential credential,
                                                            StsClient cachedBaseSts,
                                                            boolean asyncUpdate) {
        requireCredential(credential);
        CredentialAuthType authType = credential.getAuthType();
        if (authType == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "AWS 凭证认证模式不能为空");
        }
        if (authType == CredentialAuthType.RUNTIME_IDENTITY) {
            return DefaultCredentialsProvider.create();
        }
        if (authType == CredentialAuthType.AK_SK) {
            if (isBlank(credential.getAccessKeyId()) || isBlank(credential.getAccessKeySecret())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "AWS AK_SK 凭证缺少 accessKeyId 或 accessKeySecret");
            }
            return StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(credential.getAccessKeyId().trim(), credential.getAccessKeySecret().trim()));
        }
        if (authType == CredentialAuthType.STS_TOKEN) {
            if (isBlank(credential.getAccessKeyId())
                    || isBlank(credential.getAccessKeySecret())
                    || isBlank(credential.getSecurityToken())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "AWS STS_TOKEN 凭证缺少 accessKeyId、accessKeySecret 或 securityToken");
            }
            return StaticCredentialsProvider.create(AwsSessionCredentials.create(
                    credential.getAccessKeyId().trim(),
                    credential.getAccessKeySecret().trim(),
                    credential.getSecurityToken().trim()));
        }
        if (authType == CredentialAuthType.ASSUME_ROLE) {
            if (isBlank(credential.getRoleArn())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "AWS ASSUME_ROLE 凭证缺少 roleArn");
            }
            StsClient baseSts = cachedBaseSts != null ? cachedBaseSts : createBaseStsClient(credential);
            AssumeRoleRequest refreshReq = buildAssumeRoleRequest(credential);
            return StsAssumeRoleCredentialsProvider.builder()
                    .stsClient(baseSts)
                    .asyncCredentialUpdateEnabled(asyncUpdate)
                    .refreshRequest(refreshReq)
                    .build();
        }
        throw new CpaException(ErrorCode.INVALID_PARAM, "AWS 不支持的认证模式: " + authType);
    }

    AssumeRoleRequest buildAssumeRoleRequest(CloudCredential credential) {
        int defaultDuration = properties.getCredential().getDefaultRoleDurationSeconds() > 0
                ? properties.getCredential().getDefaultRoleDurationSeconds()
                : DEFAULT_ROLE_DURATION_SECONDS;
        int duration = (credential.getRoleSessionDurationSeconds() == null
                || credential.getRoleSessionDurationSeconds() <= 0)
                ? defaultDuration
                : credential.getRoleSessionDurationSeconds();
        AssumeRoleRequest.Builder builder = AssumeRoleRequest.builder()
                .roleArn(credential.getRoleArn().trim())
                .roleSessionName(isBlank(credential.getRoleSessionName())
                        ? DEFAULT_ROLE_SESSION_NAME
                        : credential.getRoleSessionName().trim())
                .durationSeconds(duration);
        if (!isBlank(credential.getExternalId())) {
            builder.externalId(credential.getExternalId().trim());
        }
        if (!isBlank(credential.getSessionPolicyJson())) {
            builder.policy(credential.getSessionPolicyJson().trim());
        }
        return builder.build();
    }

    String defaultRegion() {
        String r = properties.getProvider().getAws().getDefaultRegion();
        return isBlank(r) ? DEFAULT_REGION : r.trim();
    }

    String stsRegion() {
        String r = properties.getProvider().getAws().getStsRegion();
        return isBlank(r) ? defaultRegion() : r.trim();
    }

    private StsClient baseStsClient(CloudCredential credential) {
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "aws-base-sts",
                StsClient.class, () -> createBaseStsClient(credential));
    }

    private StsClient createBaseStsClient(CloudCredential credential) {
        AwsCredentialsProvider baseProvider;
        if (credential.isBaseFromRuntime()) {
            baseProvider = DefaultCredentialsProvider.create();
        } else {
            if (isBlank(credential.getAccessKeyId()) || isBlank(credential.getAccessKeySecret())) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "AWS ASSUME_ROLE (baseSource=STORED) 必须提供基础 accessKeyId 与 accessKeySecret");
            }
            baseProvider = StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(credential.getAccessKeyId().trim(), credential.getAccessKeySecret().trim()));
        }
        return createStsClient(baseProvider);
    }

    private Ec2Client createEc2Client(AwsCredentialsProvider provider, String regionId) {
        return Ec2Client.builder()
                .region(Region.of(regionId))
                .credentialsProvider(provider)
                .httpClientBuilder(buildHttpClientBuilder())
                .build();
    }

    private StsClient createStsClient(AwsCredentialsProvider provider) {
        return StsClient.builder()
                .region(Region.of(stsRegion()))
                .credentialsProvider(provider)
                .httpClientBuilder(buildHttpClientBuilder())
                .build();
    }

    private UrlConnectionHttpClient.Builder buildHttpClientBuilder() {
        int timeoutMs = properties.getProvider().getDefaultTimeoutMs();
        Duration d = Duration.ofMillis(timeoutMs > 0 ? timeoutMs : 20000);
        return UrlConnectionHttpClient.builder()
                .connectionTimeout(d)
                .socketTimeout(d);
    }

    private static void requireCredential(CloudCredential credential) {
        if (credential == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "AWS 凭证不能为空");
        }
    }

    private static void closeQuietly(AutoCloseable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (Exception ignored) {
            // ignore cleanup failure
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /**
     * 可释放的 STS 客户端句柄：临时调用自动清理整条 AssumeRole 依赖链，缓存调用不关闭共享客户端。
     */
    public static final class StsClientHandle implements AutoCloseable {
        private final StsClient client;
        private final AwsCredentialsProvider transientProvider;
        private final StsClient transientBaseSts;
        private final boolean closeOnExit;

        public StsClientHandle(StsClient client,
                               AwsCredentialsProvider transientProvider,
                               StsClient transientBaseSts,
                               boolean closeOnExit) {
            this.client = client;
            this.transientProvider = transientProvider;
            this.transientBaseSts = transientBaseSts;
            this.closeOnExit = closeOnExit;
        }

        public StsClient client() {
            return client;
        }

        @Override
        public void close() {
            if (!closeOnExit) {
                return;
            }
            closeQuietly(client);
            if (transientProvider instanceof AutoCloseable) {
                closeQuietly((AutoCloseable) transientProvider);
            }
            closeQuietly(transientBaseSts);
        }
    }
}
