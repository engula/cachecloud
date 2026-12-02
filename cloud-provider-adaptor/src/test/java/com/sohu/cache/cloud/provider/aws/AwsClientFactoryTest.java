package com.sohu.cache.cloud.provider.aws;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleCredentialsProvider;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AwsClientFactory 单元测试（无外网调用）：覆盖 4 种认证模式（含 ASSUME_ROLE STORED/RUNTIME）、区域缓存与驱逐关闭
 */
public class AwsClientFactoryTest {

    private CredentialClientRegistry registry;
    private CpaProperties properties;
    private AwsClientFactory factory;

    @Before
    public void setUp() {
        registry = new CredentialClientRegistry();
        properties = new CpaProperties();
        properties.getProvider().setDefaultTimeoutMs(15000);
        properties.getProvider().getAws().setDefaultRegion("us-east-1");
        properties.getProvider().getAws().setStsRegion("us-east-1");
        factory = new AwsClientFactory(registry, properties);
    }

    @After
    public void tearDown() {
        registry.evictAll();
    }

    @Test
    public void buildsMatchingCredentialsProviderForAllFourAuthTypes() {
        // 1. AK_SK
        CloudCredential akSk = new CloudCredential();
        akSk.setId(1L);
        akSk.setProviderCode("aws");
        akSk.setAuthType(CredentialAuthType.AK_SK);
        akSk.setAccessKeyId("UNITTESTAWSAK01");
        akSk.setAccessKeySecret("unit-test-aws-sk-1");
        AwsCredentialsProvider p1 = factory.buildCredentialsProvider(akSk, null);
        assertThat(p1).isInstanceOf(StaticCredentialsProvider.class);
        AwsCredentials resolved1 = p1.resolveCredentials();
        assertThat(resolved1).isInstanceOf(AwsBasicCredentials.class);
        assertThat(resolved1.accessKeyId()).isEqualTo("UNITTESTAWSAK01");

        // 2. STS_TOKEN
        CloudCredential sts = new CloudCredential();
        sts.setId(2L);
        sts.setProviderCode("aws");
        sts.setAuthType(CredentialAuthType.STS_TOKEN);
        sts.setAccessKeyId("UNITTESTAWSSTS1");
        sts.setAccessKeySecret("unit-test-sts-sk");
        sts.setSecurityToken("unit-test-session-token");
        AwsCredentialsProvider p2 = factory.buildCredentialsProvider(sts, null);
        assertThat(p2.resolveCredentials()).isInstanceOf(AwsSessionCredentials.class);
        assertThat(((AwsSessionCredentials) p2.resolveCredentials()).sessionToken()).isEqualTo("unit-test-session-token");

        // 3. ASSUME_ROLE (baseSource=RUNTIME 跨账号 BYOC)
        CloudCredential roleRt = new CloudCredential();
        roleRt.setId(3L);
        roleRt.setProviderCode("aws");
        roleRt.setAuthType(CredentialAuthType.ASSUME_ROLE);
        roleRt.setBaseFromRuntime(true);
        roleRt.setRoleArn("arn:aws:iam::112233445566:role/cachecloud-provider");
        roleRt.setRoleSessionName("cpa-byoc");
        roleRt.setExternalId("ext1234567890abc");
        roleRt.setRoleSessionDurationSeconds(1800);
        roleRt.setSessionPolicyJson("{\"Version\":\"2012-10-17\",\"Statement\":[]}");

        AssumeRoleRequest req = factory.buildAssumeRoleRequest(roleRt);
        assertThat(req.roleArn()).isEqualTo("arn:aws:iam::112233445566:role/cachecloud-provider");
        assertThat(req.roleSessionName()).isEqualTo("cpa-byoc");
        assertThat(req.externalId()).isEqualTo("ext1234567890abc");
        assertThat(req.durationSeconds()).isEqualTo(1800);
        assertThat(req.policy()).isEqualTo("{\"Version\":\"2012-10-17\",\"Statement\":[]}");

        AwsCredentialsProvider p3 = factory.credentialsProvider(roleRt);
        assertThat(p3).isInstanceOf(StsAssumeRoleCredentialsProvider.class);

        // 4. ASSUME_ROLE (baseSource=STORED)
        CloudCredential roleStored = new CloudCredential();
        roleStored.setId(4L);
        roleStored.setProviderCode("aws");
        roleStored.setAuthType(CredentialAuthType.ASSUME_ROLE);
        roleStored.setBaseFromRuntime(false);
        roleStored.setAccessKeyId("UNITTESTBASE01");
        roleStored.setAccessKeySecret("unit-test-base-sk");
        roleStored.setRoleArn("arn:aws:iam::112233445566:role/cachecloud-provider");
        assertThat(factory.credentialsProvider(roleStored)).isInstanceOf(StsAssumeRoleCredentialsProvider.class);

        // 5. RUNTIME_IDENTITY
        CloudCredential rt = new CloudCredential();
        rt.setId(5L);
        rt.setProviderCode("aws");
        rt.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        assertThat(factory.buildCredentialsProvider(rt, null)).isInstanceOf(DefaultCredentialsProvider.class);
    }

    @Test
    public void cachesEc2AndStsClientsPerRegionAndEvictsOnKeyRotation() {
        CloudCredential cred = new CloudCredential();
        cred.setId(10L);
        cred.setProviderCode("aws");
        cred.setAuthType(CredentialAuthType.AK_SK);
        cred.setAccessKeyId("UNITTESTAWSAK10");
        cred.setAccessKeySecret("unit-test-aws-sk-10");

        Ec2Client ec2East1 = factory.ec2Client(cred, "us-east-1");
        Ec2Client ec2East2 = factory.ec2Client(cred, "us-east-1");
        Ec2Client ec2West = factory.ec2Client(cred, "us-west-2");
        StsClient sts = factory.stsClient(cred);

        assertThat(ec2East1).isSameAs(ec2East2);
        assertThat(ec2East1).isNotSameAs(ec2West);
        assertThat(sts).isNotNull();

        // 密钥轮换 -> 重新构造并关闭旧客户端
        cred.setAccessKeySecret("unit-test-aws-sk-10-rotated");
        Ec2Client ec2Rotated = factory.ec2Client(cred, "us-east-1");
        assertThat(ec2Rotated).isNotSameAs(ec2East1);

        // null 凭证抛 INVALID_PARAM
        assertThatThrownBy(() -> factory.ec2Client(null, "us-east-1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        // openStsClient：临时 ASSUME_ROLE 凭证（id == null）可安全创建并无泄漏关闭
        CloudCredential transientRole = new CloudCredential();
        transientRole.setProviderCode("aws");
        transientRole.setAuthType(CredentialAuthType.ASSUME_ROLE);
        transientRole.setBaseFromRuntime(false);
        transientRole.setAccessKeyId("UNITTESTTEMP01");
        transientRole.setAccessKeySecret("unit-test-temp-sk");
        transientRole.setRoleArn("arn:aws:iam::112233445566:role/cachecloud-provider");
        try (AwsClientFactory.StsClientHandle h = factory.openStsClient(transientRole)) {
            assertThat(h.client()).isNotNull();
        }
    }
}
