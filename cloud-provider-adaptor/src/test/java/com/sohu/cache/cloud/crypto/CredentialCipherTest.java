package com.sohu.cache.cloud.crypto;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import org.junit.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AesGcmCredentialCipher 单元测试（使用 tdd-conventions.md 固定测试密钥）
 */
public class CredentialCipherTest {

    private static final String TEST_KEY_A = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private static final String TEST_KEY_B = Base64.getEncoder().encodeToString(new byte[]{
            31, 30, 29, 28, 27, 26, 25, 24, 23, 22, 21, 20, 19, 18, 17, 16,
            15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0
    });

    @Test
    public void roundTripsAsciiEmptyAndUnicodePlaintext() {
        CredentialCipher cipher = new AesGcmCredentialCipher(TEST_KEY_A);

        String encAscii = cipher.encrypt("sample-credential-value");
        assertThat(encAscii).startsWith("v1:");
        assertThat(cipher.decrypt(encAscii)).isEqualTo("sample-credential-value");

        String encEmpty = cipher.encrypt("");
        assertThat(encEmpty).startsWith("v1:");
        assertThat(cipher.decrypt(encEmpty)).isEqualTo("");

        String encUnicode = cipher.encrypt("测试凭证-日本語-emoji🔐");
        assertThat(cipher.decrypt(encUnicode)).isEqualTo("测试凭证-日本語-emoji🔐");

        assertThat(cipher.encrypt(null)).isNull();
        assertThat(cipher.decrypt(null)).isNull();
    }

    @Test
    public void producesDistinctCiphertextForSamePlaintextDueToUniqueIv() {
        CredentialCipher cipher = new AesGcmCredentialCipher(TEST_KEY_A);

        String first = cipher.encrypt("same-value");
        String second = cipher.encrypt("same-value");

        assertThat(first).isNotEqualTo(second);
        assertThat(cipher.decrypt(first)).isEqualTo("same-value");
        assertThat(cipher.decrypt(second)).isEqualTo("same-value");
    }

    @Test
    public void throwsCpaExceptionWhenDecryptingWithWrongKey() {
        CredentialCipher cipherA = new AesGcmCredentialCipher(TEST_KEY_A);
        CredentialCipher cipherB = new AesGcmCredentialCipher(TEST_KEY_B);

        String encrypted = cipherA.encrypt("secret-payload");

        assertThatThrownBy(() -> cipherB.decrypt(encrypted))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }

    @Test
    public void rejectsMissingOrUnknownVersionPrefix() {
        CredentialCipher cipher = new AesGcmCredentialCipher(TEST_KEY_A);

        assertThatThrownBy(() -> cipher.decrypt("v2:AAAA"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        assertThatThrownBy(() -> cipher.decrypt("not-prefixed"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }

    @Test
    public void rejectsTruncatedOrMalformedPayload() {
        CredentialCipher cipher = new AesGcmCredentialCipher(TEST_KEY_A);

        assertThatThrownBy(() -> cipher.decrypt("v1:!!!not-base64!!!"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);

        assertThatThrownBy(() -> cipher.decrypt("v1:" + Base64.getEncoder().encodeToString(new byte[10])))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
    }
}
