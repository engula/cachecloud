package com.sohu.cache.cloud.common;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SecretMaskingConverter 与 SecretMaskingThrowableConverter 单元测试：
 * 验证 JSON、带引号/无引号键值对、SigV4 Header、云厂商 AK、PEM 私钥与异常堆栈均被脱敏且正常日志不受影响
 */
public class SecretMaskingConverterTest {

    @Test
    public void redactsJsonQuotedAndUnquotedKvHeaderSigV4CloudKeysAndPemPrivateKeys() {
        String fakeAwsAk = "AKIA" + "0123456789ABCDEF";
        String fakeAwsSts = "ASIA" + "FEDCBA9876543210";
        String fakeAliAk = "LTAI" + "5tUnitTestKey123456";

        String json = "{\"accessKeySecret\":\"sec-val-1\",\"securityToken\":\"tok-val-2\",\"userData\":\"I2Nsb3Vk\",\"name\":\"prod-cred\"}";
        String maskedJson = SecretMaskingConverter.mask(json);
        assertThat(maskedJson)
                .doesNotContain("sec-val-1")
                .doesNotContain("tok-val-2")
                .doesNotContain("I2Nsb3Vk")
                .contains("\"name\":\"prod-cred\"")
                .contains("***REDACTED***");

        String quotedKv = "Cred{accessKeySecret='quoted-sec-1', sshPassword=\"quoted-pw-2\", name='ok'}";
        String maskedQuoted = SecretMaskingConverter.mask(quotedKv);
        assertThat(maskedQuoted)
                .doesNotContain("quoted-sec-1")
                .doesNotContain("quoted-pw-2")
                .contains("name='ok'")
                .contains("accessKeySecret='***REDACTED***'")
                .contains("sshPassword=\"***REDACTED***\"");

        String kv = "X-CPA-Signature: deadbeef0123, Authorization: AWS4-HMAC-SHA256 Credential=test, Signature=sigv4hex9988, "
                + "sshPassword=my-pass-99, encryptKey=base64key==, CPA_CLIENT_CACHECLOUD_WEB_SECRET=env-hmac-77";
        String maskedKv = SecretMaskingConverter.mask(kv);
        assertThat(maskedKv)
                .doesNotContain("deadbeef0123")
                .doesNotContain("sigv4hex9988")
                .doesNotContain("my-pass-99")
                .doesNotContain("base64key==")
                .doesNotContain("env-hmac-77");

        String cloudKeys = "aws=" + fakeAwsAk + " sts=" + fakeAwsSts + " ali=" + fakeAliAk;
        String maskedKeys = SecretMaskingConverter.mask(cloudKeys);
        assertThat(maskedKeys)
                .doesNotContain(fakeAwsAk)
                .doesNotContain(fakeAwsSts)
                .doesNotContain(fakeAliAk)
                .contains("***REDACTED_AK***");

        String pem = "key=-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEAtest\n-----END RSA PRIVATE KEY----- done";
        String maskedPem = SecretMaskingConverter.mask(pem);
        assertThat(maskedPem)
                .doesNotContain("MIIEowIBAAKCAQEAtest")
                .contains("***REDACTED_PRIVATE_KEY***")
                .endsWith(" done");

        String fakeGcpToken = "ya29." + "a0AfH6SMUnitTestOAuth2TokenValue1234-";
        String gcpJson = "{\"private_key\":\"sa-private-key-body\",\"token\":\"" + fakeGcpToken + "\"}";
        String maskedGcp = SecretMaskingConverter.mask(gcpJson);
        assertThat(maskedGcp)
                .doesNotContain("sa-private-key-body")
                .doesNotContain(fakeGcpToken)
                .contains("***REDACTED***")
                .contains("***REDACTED_OAUTH_TOKEN***");
    }

    @Test
    public void redactsOpaqueValueUnderBareTokenKey() {
        String masked = SecretMaskingConverter.mask("token=unit-opaque-value-01");
        assertThat(masked)
                .doesNotContain("unit-opaque-value-01")
                .contains("token=***REDACTED***");
    }

    @Test
    public void redactsOpaqueValueUnderJsonTokenKey() {
        String masked = SecretMaskingConverter.mask("{\"token\":\"unit-opaque-value-02\"}");
        assertThat(masked)
                .doesNotContain("unit-opaque-value-02")
                .contains("\"token\":\"***REDACTED***\"");
    }

    @Test
    public void keepsOAuthMarkerForYa29TokenUnderTokenKey() {
        String fakeGcpToken = "ya29." + "a0AfH6SMUnitTestOAuth2TokenValue1234-";
        String masked = SecretMaskingConverter.mask("{\"token\":\"" + fakeGcpToken + "\"}");
        assertThat(masked)
                .doesNotContain(fakeGcpToken)
                .contains("***REDACTED_OAUTH_TOKEN***");
    }

    @Test
    public void keepsAlreadyRedactedValueUnchanged() {
        String once = SecretMaskingConverter.mask(
                "{\"token\":\"unit-opaque-value-03\",\"secretKey\":\"unit-opaque-value-04\"}");
        assertThat(once).contains("***REDACTED***");
        assertThat(SecretMaskingConverter.mask(once)).isEqualTo(once);
    }

    @Test
    public void masksLongLogLineWithinLinearTimeBudget() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16000; i++) {
            sb.append('a');
        }
        String line = sb.toString();

        long start = System.nanoTime();
        SecretMaskingConverter.mask(line);
        long costMs = (System.nanoTime() - start) / 1000000L;

        // 旧实现为 O(N²)（同样输入需 8 秒量级），修复后应为毫秒级
        assertThat(costMs).isLessThan(2000L);
    }

    @Test
    public void preservesNormalOperationalLogMessagesAndMasksThrowableStacks() {
        String normal = "POST /v1/vms requestId=req-123 instanceId=i-0abc12345 status=RUNNING vpcId=vpc-12345";
        assertThat(SecretMaskingConverter.mask(normal)).isEqualTo(normal);
        assertThat(SecretMaskingConverter.mask(null)).isNull();
        assertThat(SecretMaskingConverter.mask("")).isEmpty();

        ILoggingEvent event = mock(ILoggingEvent.class);
        when(event.getFormattedMessage()).thenReturn("client failed secretKey=top-secret-xyz retry=1");
        SecretMaskingConverter converter = new SecretMaskingConverter();
        assertThat(converter.convert(event))
                .doesNotContain("top-secret-xyz")
                .contains("secretKey=***REDACTED***")
                .contains("retry=1");

        // 异常堆栈及嵌套 cause 脱敏
        String fakeAwsAk = "AKIA" + "9988776655443322";
        IllegalStateException root = new IllegalStateException("SDK failed for " + fakeAwsAk + " accessKeySecret='leak-in-cause'");
        RuntimeException outer = new RuntimeException("request failed X-CPA-Signature: leak-sig-001", root);
        SecretMaskingThrowableConverter exConverter = new SecretMaskingThrowableConverter();
        exConverter.start();
        String rendered = exConverter.throwableProxyToString(new ThrowableProxy(outer));
        assertThat(rendered)
                .doesNotContain(fakeAwsAk)
                .doesNotContain("leak-in-cause")
                .doesNotContain("leak-sig-001")
                .contains("***REDACTED***")
                .contains("***REDACTED_AK***");
    }
}
