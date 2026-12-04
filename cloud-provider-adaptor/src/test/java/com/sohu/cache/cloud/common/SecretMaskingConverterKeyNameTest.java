package com.sohu.cache.cloud.common;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;
import java.util.Collection;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SecretMaskingConverter 键名覆盖矩阵：驼峰、下划线与短横线形式的敏感字段名都必须脱敏
 */
@RunWith(Parameterized.class)
public class SecretMaskingConverterKeyNameTest {

    private final String input;
    private final String secret;

    public SecretMaskingConverterKeyNameTest(String input, String secret) {
        this.input = input;
        this.secret = secret;
    }

    @Parameterized.Parameters(name = "{0}")
    public static Collection<Object[]> sensitiveKeyNames() {
        return Arrays.asList(new Object[][]{
                {"{\"secretAccessKey\":\"unit-secret-1\"}", "unit-secret-1"},
                {"aws_secret_access_key=unit-secret-2", "unit-secret-2"},
                {"x-amz-security-token=unit-secret-3", "unit-secret-3"},
                {"X-Amz-Security-Token: unit-secret-4", "unit-secret-4"},
                {"clientSecret=unit-secret-5", "unit-secret-5"},
                {"password=unit-secret-6", "unit-secret-6"},
                {"{\"password\":\"unit-secret-7\"}", "unit-secret-7"},
                {"{\"client_secret\":\"unit-secret-8\"}", "unit-secret-8"},
                // 裸 token 键也必须脱敏（GCP Service Account JSON 的 refresh_token 是不透明值）
                {"{\"token\":\"unit-opaque-token-9\"}", "unit-opaque-token-9"},
                {"token=unit-opaque-token-10", "unit-opaque-token-10"},
                {"{\"refresh_token\":\"unit-opaque-token-11\"}", "unit-opaque-token-11"},
                {"refreshToken=unit-opaque-token-12", "unit-opaque-token-12"},
                {"{\"access_token\":\"unit-opaque-token-13\"}", "unit-opaque-token-13"}
        });
    }

    @Test
    public void redactsValueOfSensitiveKeyName() {
        String masked = SecretMaskingConverter.mask(input);

        assertThat(masked).doesNotContain(secret);
        assertThat(masked).contains("***REDACTED***");
    }
}
