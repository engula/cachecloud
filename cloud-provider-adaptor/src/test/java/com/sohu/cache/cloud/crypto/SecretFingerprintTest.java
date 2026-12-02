package com.sohu.cache.cloud.crypto;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SecretFingerprint 单元测试
 */
public class SecretFingerprintTest {

    private static final String TEST_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    @Test
    public void isDeterministicHexAndNonReversible() {
        SecretFingerprint fp = new SecretFingerprint(TEST_KEY);

        String a = fp.of("aws", "AK_SK", "SAMPLEKEY123456");
        String b = fp.of("aws", "AK_SK", "SAMPLEKEY123456");

        assertThat(a).isEqualTo(b);
        assertThat(a).matches("^[0-9a-f]{64}$");
        assertThat(a).doesNotContain("SAMPLEKEY123456");
    }

    @Test
    public void changesWhenProviderAuthTypeOrDiscriminatorChanges() {
        SecretFingerprint fp = new SecretFingerprint(TEST_KEY);

        String awsAk = fp.of("aws", "AK_SK", "ID-1");
        String aliyunAk = fp.of("aliyun", "AK_SK", "ID-1");
        String awsSts = fp.of("aws", "STS_TOKEN", "ID-1");
        String role1 = fp.of("aws", "ASSUME_ROLE", "arn:aws:iam::112233445566:role/role-a");
        String role2 = fp.of("aws", "ASSUME_ROLE", "arn:aws:iam::112233445566:role/role-b");
        String runtimeAws = fp.of("aws", "RUNTIME_IDENTITY", "runtime");

        assertThat(awsAk).isNotEqualTo(aliyunAk);
        assertThat(awsAk).isNotEqualTo(awsSts);
        assertThat(role1).isNotEqualTo(role2);
        assertThat(runtimeAws).isNotEqualTo(awsAk);
    }
}
