package com.sohu.cache.cloud.provider.aliyun;

import com.aliyun.credentials.models.Config;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AliyunClientFactory 单元测试（无外网调用）：覆盖 4 种认证模式 Config 构造、baseFromRuntime 拦截、客户端按区域缓存与驱逐
 */
public class AliyunClientFactoryTest {

    private CredentialClientRegistry registry;
    private CpaProperties properties;
    private AliyunClientFactory factory;

    @Before
    public void setUp() {
        registry = new CredentialClientRegistry();
        properties = new CpaProperties();
        properties.getProvider().setDefaultTimeoutMs(15000);
        factory = new AliyunClientFactory(registry, properties);
    }

    @Test
    public void buildsConfigForAkSkStsAssumeRoleAndRuntimeIdentity() {
        // 1. AK_SK
        CloudCredential akSk = new CloudCredential();
        akSk.setId(1L);
        akSk.setProviderCode("aliyun");
        akSk.setAuthType(CredentialAuthType.AK_SK);
        akSk.setAccessKeyId("UNITTESTAK0001");
        akSk.setAccessKeySecret("unit-test-secret-1");

        Config c1 = factory.buildCredentialConfig(akSk);
        assertThat(c1.getType()).isEqualTo("access_key");
        assertThat(c1.getAccessKeyId()).isEqualTo("UNITTESTAK0001");
        assertThat(c1.getAccessKeySecret()).isEqualTo("unit-test-secret-1");
        assertThat(c1.getConnectTimeout()).isEqualTo(15000);

        // 2. STS_TOKEN
        CloudCredential sts = new CloudCredential();
        sts.setId(2L);
        sts.setProviderCode("aliyun");
        sts.setAuthType(CredentialAuthType.STS_TOKEN);
        sts.setAccessKeyId("UNITTESTSTS001");
        sts.setAccessKeySecret("unit-test-sts-sk");
        sts.setSecurityToken("unit-test-token");

        Config c2 = factory.buildCredentialConfig(sts);
        assertThat(c2.getType()).isEqualTo("sts");
        assertThat(c2.getSecurityToken()).isEqualTo("unit-test-token");

        // 3. ASSUME_ROLE (STORED)
        CloudCredential role = new CloudCredential();
        role.setId(3L);
        role.setProviderCode("aliyun");
        role.setAuthType(CredentialAuthType.ASSUME_ROLE);
        role.setBaseFromRuntime(false);
        role.setAccessKeyId("UNITTESTBASE01");
        role.setAccessKeySecret("unit-test-base-sk");
        role.setRoleArn("acs:ram::1234567890123456:role/cachecloud-provider");
        role.setRoleSessionName("cpa-session");
        role.setExternalId("ext-1234567890ab");
        role.setSessionPolicyJson("{\"Version\":\"1\",\"Statement\":[]}");
        role.setRoleSessionDurationSeconds(1800);

        Config c3 = factory.buildCredentialConfig(role);
        assertThat(c3.getType()).isEqualTo("ram_role_arn");
        assertThat(c3.getRoleArn()).isEqualTo("acs:ram::1234567890123456:role/cachecloud-provider");
        assertThat(c3.getRoleSessionName()).isEqualTo("cpa-session");
        assertThat(c3.getExternalId()).isEqualTo("ext-1234567890ab");
        assertThat(c3.getPolicy()).isEqualTo("{\"Version\":\"1\",\"Statement\":[]}");
        assertThat(c3.getRoleSessionExpiration()).isEqualTo(1800);

        // 4. RUNTIME_IDENTITY -> null Config（走默认链）
        CloudCredential rt = new CloudCredential();
        rt.setId(4L);
        rt.setProviderCode("aliyun");
        rt.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        assertThat(factory.buildCredentialConfig(rt)).isNull();
    }

    @Test
    public void rejectsAssumeRoleWithBaseFromRuntime() {
        CloudCredential bad = new CloudCredential();
        bad.setId(5L);
        bad.setProviderCode("aliyun");
        bad.setAuthType(CredentialAuthType.ASSUME_ROLE);
        bad.setBaseFromRuntime(true);
        bad.setRoleArn("acs:ram::1234567890123456:role/cachecloud-provider");

        assertThatThrownBy(() -> factory.buildCredentialConfig(bad))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        // null 凭证抛 INVALID_PARAM 而非 NPE
        assertThatThrownBy(() -> factory.ecsClient(null, "cn-hangzhou"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }

    @Test
    public void cachesEcsAndVpcClientsPerCredentialAndRegionAndEvictsOnRotation() {
        CloudCredential cred = new CloudCredential();
        cred.setId(10L);
        cred.setProviderCode("aliyun");
        cred.setAuthType(CredentialAuthType.AK_SK);
        cred.setAccessKeyId("UNITTESTAK0010");
        cred.setAccessKeySecret("unit-test-secret-10");

        com.aliyun.ecs20140526.Client ecsHz1 = factory.ecsClient(cred, "cn-hangzhou");
        com.aliyun.ecs20140526.Client ecsHz2 = factory.ecsClient(cred, "cn-hangzhou");
        com.aliyun.ecs20140526.Client ecsBj = factory.ecsClient(cred, "cn-beijing");
        com.aliyun.vpc20160428.Client vpcHz = factory.vpcClient(cred, "cn-hangzhou");
        com.aliyun.sts20150401.Client sts = factory.stsClient(cred);

        assertThat(ecsHz1).isSameAs(ecsHz2);
        assertThat(ecsHz1).isNotSameAs(ecsBj);
        assertThat(vpcHz).isNotNull();
        assertThat(sts).isNotNull();

        // 密钥轮换后重新创建客户端
        cred.setAccessKeySecret("unit-test-secret-10-rotated");
        com.aliyun.ecs20140526.Client ecsHzAfterRotate = factory.ecsClient(cred, "cn-hangzhou");
        assertThat(ecsHzAfterRotate).isNotSameAs(ecsHz1);

        // 未落库凭证（id=null，用于创建前校验）不走缓存且不抛 NPE
        CloudCredential transientCred = new CloudCredential();
        transientCred.setProviderCode("aliyun");
        transientCred.setAuthType(CredentialAuthType.AK_SK);
        transientCred.setAccessKeyId("UNITTESTAK0099");
        transientCred.setAccessKeySecret("unit-test-secret-99");
        assertThat(factory.stsClient(transientCred)).isNotNull();
    }
}
