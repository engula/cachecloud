package com.sohu.cache.cloud.provider.gcp;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ImpersonatedCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * GcpClientFactory 单元测试（无外网、动态生成临时 RSA 密钥，不内嵌任何静态私钥）：
 * 验证 4 类认证模式（AK_SK SA JSON、STS_TOKEN OAuth2、ASSUME_ROLE STORED/RUNTIME、RUNTIME_IDENTITY）、projectId 推断与缓存轮换
 */
public class GcpClientFactoryTest {

    private CredentialClientRegistry registry;
    private CpaProperties properties;
    private GcpClientFactory factory;
    private String syntheticSaJson;

    @Before
    public void setUp() throws Exception {
        registry = new CredentialClientRegistry();
        properties = new CpaProperties();
        GoogleCredentials stubAdc = GoogleCredentials.create(
                new AccessToken("unit-test-adc-token", new Date(System.currentTimeMillis() + 3600_000L)));
        factory = new GcpClientFactory(registry, properties, () -> stubAdc);
        syntheticSaJson = generateSyntheticServiceAccountJson("my-gcp-project", "cpa-bot@my-gcp-project.iam.gserviceaccount.com");
    }

    @After
    public void tearDown() {
        registry.evictAll();
    }

    @Test
    public void buildsGoogleCredentialsForAllFourAuthTypesAndResolvesProjectId() {
        // 1. AK_SK (Service Account JSON)
        CloudCredential saCred = new CloudCredential();
        saCred.setId(1L);
        saCred.setProviderCode("gcp");
        saCred.setAuthType(CredentialAuthType.AK_SK);
        saCred.setAccessKeyId("cpa-bot@my-gcp-project.iam.gserviceaccount.com");
        saCred.setAccessKeySecret(syntheticSaJson);

        GoogleCredentials gc1 = factory.buildGoogleCredentials(saCred);
        assertThat(gc1).isInstanceOf(ServiceAccountCredentials.class);
        assertThat(factory.resolveProjectId(saCred, gc1)).isEqualTo("my-gcp-project");
        assertThat(factory.resolvePrincipalEmail(saCred, gc1)).isEqualTo("cpa-bot@my-gcp-project.iam.gserviceaccount.com");

        // 2. STS_TOKEN (OAuth2 Access Token)
        CloudCredential oauthCred = new CloudCredential();
        oauthCred.setId(2L);
        oauthCred.setProviderCode("gcp");
        oauthCred.setAuthType(CredentialAuthType.STS_TOKEN);
        oauthCred.setSecurityToken("unit-test-oauth2-token");
        oauthCred.setTokenExpiration(new Date(System.currentTimeMillis() + 3600_000L));
        oauthCred.setExtra(Collections.<String, Object>singletonMap("projectId", "oauth-proj"));

        GoogleCredentials gc2 = factory.buildGoogleCredentials(oauthCred);
        assertThat(gc2.getAccessToken().getTokenValue()).isEqualTo("unit-test-oauth2-token");
        assertThat(factory.resolveProjectId(oauthCred, gc2)).isEqualTo("oauth-proj");

        // 3. ASSUME_ROLE (baseSource=RUNTIME 跨项目 BYOC)
        CloudCredential impRuntime = new CloudCredential();
        impRuntime.setId(3L);
        impRuntime.setProviderCode("gcp");
        impRuntime.setAuthType(CredentialAuthType.ASSUME_ROLE);
        impRuntime.setBaseFromRuntime(true);
        impRuntime.setRoleArn("target-sa@target-byoc-proj.iam.gserviceaccount.com");
        impRuntime.setRoleSessionDurationSeconds(1800);

        GoogleCredentials gc3 = factory.buildGoogleCredentials(impRuntime);
        assertThat(gc3).isInstanceOf(ImpersonatedCredentials.class);
        assertThat(factory.resolveProjectId(impRuntime, gc3)).isEqualTo("target-byoc-proj");

        // 4. ASSUME_ROLE (baseSource=STORED)
        CloudCredential impStored = new CloudCredential();
        impStored.setId(4L);
        impStored.setProviderCode("gcp");
        impStored.setAuthType(CredentialAuthType.ASSUME_ROLE);
        impStored.setBaseFromRuntime(false);
        impStored.setAccessKeySecret(syntheticSaJson);
        impStored.setRoleArn("target-sa@target-byoc-proj.iam.gserviceaccount.com");
        assertThat(factory.buildGoogleCredentials(impStored)).isInstanceOf(ImpersonatedCredentials.class);

        // 5. RUNTIME_IDENTITY（含 GCE Metadata Server projectId 回退）
        GcpClientFactory metaFactory = new GcpClientFactory(registry, properties,
                () -> GoogleCredentials.create(new AccessToken("unit-test-adc-token", new Date(System.currentTimeMillis() + 3600_000L))),
                () -> "meta-detected-gcp-proj");
        CloudCredential rt = new CloudCredential();
        rt.setId(5L);
        rt.setProviderCode("gcp");
        rt.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        GoogleCredentials gc5 = metaFactory.buildGoogleCredentials(rt);
        assertThat(metaFactory.resolveProjectId(rt, gc5)).isEqualTo("meta-detected-gcp-proj");

        // 6. 距过期不足 5 分钟的静态 OAuth2 Token 不触发 IllegalStateException（刷新余量为 0）
        CloudCredential soonExp = new CloudCredential();
        soonExp.setProviderCode("gcp");
        soonExp.setAuthType(CredentialAuthType.STS_TOKEN);
        soonExp.setSecurityToken("short-lived-oauth2-token");
        soonExp.setTokenExpiration(new Date(System.currentTimeMillis() + 120_000L)); // 仅剩 2 分钟
        soonExp.setExtra(Collections.<String, Object>singletonMap("projectId", "oauth-proj"));
        GoogleCredentials soonCreds = factory.buildGoogleCredentials(soonExp);
        try {
            assertThat(soonCreds.getRequestMetadata()).containsKey("Authorization");
        } catch (Exception ex) {
            throw new AssertionError("2分钟后过期的静态 OAuth2 Token 不应触发刷新异常", ex);
        }

        // 7. 无效 SA JSON 错误消息不回显敏感内容
        CloudCredential badSa = new CloudCredential();
        badSa.setProviderCode("gcp");
        badSa.setAuthType(CredentialAuthType.AK_SK);
        badSa.setAccessKeySecret("{\"bad\":\"SENSITIVE_RAW_SNIPPET_999\"}");
        assertThatThrownBy(() -> factory.buildGoogleCredentials(badSa))
                .isInstanceOf(CpaException.class)
                .hasMessageNotContaining("SENSITIVE_RAW_SNIPPET_999");
    }

    @Test
    public void cachesComputeClientAndInvalidatesWhenProjectChanges() {
        CloudCredential cred = new CloudCredential();
        cred.setId(10L);
        cred.setProviderCode("gcp");
        cred.setAuthType(CredentialAuthType.STS_TOKEN);
        cred.setSecurityToken("tok-1");
        cred.setExtra(Collections.<String, Object>singletonMap("projectId", "proj-a"));

        GcpComputeClient c1 = factory.computeClient(cred);
        GcpComputeClient c2 = factory.computeClient(cred);
        assertThat(c1).isSameAs(c2);
        assertThat(c1.getProjectId()).isEqualTo("proj-a");

        // 修改 extra.projectId -> cacheKey 变化，自动创建新客户端
        cred.setExtra(Collections.<String, Object>singletonMap("projectId", "proj-b"));
        GcpComputeClient c3 = factory.computeClient(cred);
        assertThat(c3).isNotSameAs(c1);
        assertThat(c3.getProjectId()).isEqualTo("proj-b");

        // 缺少 projectId 抛 INVALID_PARAM
        CloudCredential noProj = new CloudCredential();
        noProj.setProviderCode("gcp");
        noProj.setAuthType(CredentialAuthType.STS_TOKEN);
        noProj.setSecurityToken("tok-2");
        assertThatThrownBy(() -> factory.computeClient(noProj))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }

    private static String generateSyntheticServiceAccountJson(String projectId, String clientEmail) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair kp = gen.generateKeyPair();
        String b64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String pem = "-----BEGIN PRIVATE KEY-----\\n" + b64 + "\\n-----END PRIVATE KEY-----\\n";
        return "{"
                + "\"type\":\"service_account\","
                + "\"project_id\":\"" + projectId + "\","
                + "\"private_key_id\":\"unit-test-key-id\","
                + "\"private_key\":\"" + pem + "\","
                + "\"client_email\":\"" + clientEmail + "\","
                + "\"client_id\":\"100000000000000000001\","
                + "\"auth_uri\":\"https://accounts.google.com/o/oauth2/auth\","
                + "\"token_uri\":\"https://oauth2.googleapis.com/token\""
                + "}";
    }
}
