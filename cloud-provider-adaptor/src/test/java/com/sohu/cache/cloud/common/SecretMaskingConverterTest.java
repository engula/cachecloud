package com.sohu.cache.cloud.common;

import ch.qos.logback.classic.spi.ILoggingEvent;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SecretMaskingConverter 单元测试：验证 JSON、KV、Header、云厂商 AK 与 PEM 私钥均被脱敏且正常日志不受影响
 */
public class SecretMaskingConverterTest {

    @Test
    public void redactsJsonKvHeaderCloudKeysAndPemPrivateKeys() {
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

        String kv = "X-CPA-Signature: deadbeef0123, Authorization: Bearer jwt.token.body, sshPassword=my-pass-99, encryptKey=base64key==";
        String maskedKv = SecretMaskingConverter.mask(kv);
        assertThat(maskedKv)
                .doesNotContain("deadbeef0123")
                .doesNotContain("jwt.token.body")
                .doesNotContain("my-pass-99")
                .doesNotContain("base64key==");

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
    }

    @Test
    public void preservesNormalOperationalLogMessagesAndConvertsLoggingEvent() {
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
    }
}
