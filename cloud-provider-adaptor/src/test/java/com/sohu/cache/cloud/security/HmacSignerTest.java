package com.sohu.cache.cloud.security;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HmacSigner 单元测试（使用 tdd-conventions.md 固定测试向量）
 */
public class HmacSignerTest {

    private static final String SECRET = "unit-test-secret-key";
    private static final String TIMESTAMP = "1730419200";
    private static final String NONCE = "11111111-1111-1111-1111-111111111111";
    private static final String EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String GET_PROVIDERS_SIG = "KchSw5A6YhLqoyuYfjOFn/5xfVDv9PUDy6WJQqeST2Y=";
    private static final String POST_CREDENTIALS_SIG = "LpEOP9kXKAGd3C1/CH02fMXv2nMJnu00jSGzpC40C2U=";

    @Test
    public void hashesEmptyBodyToKnownSha256() {
        assertThat(HmacSigner.sha256Hex(new byte[0])).isEqualTo(EMPTY_SHA256);
        assertThat(HmacSigner.sha256Hex(null)).isEqualTo(EMPTY_SHA256);
    }

    @Test
    public void matchesFixedGetVector() {
        String bodyHash = HmacSigner.sha256Hex(new byte[0]);
        String sts = HmacSigner.stringToSign("GET", "/v1/providers", TIMESTAMP, NONCE, bodyHash);
        String sig = HmacSigner.sign(SECRET, sts);

        assertThat(sig).isEqualTo(GET_PROVIDERS_SIG);
        assertThat(HmacSigner.verify(SECRET, sig, sts)).isTrue();
    }

    @Test
    public void matchesFixedPostJsonVector() {
        byte[] body = "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        String bodyHash = HmacSigner.sha256Hex(body);
        assertThat(bodyHash).isEqualTo("0229d37e33daae149bf40543a5ce1db4459d10f830d5139279aa2bfd5f6485a1");

        String sts = HmacSigner.stringToSign("POST", "/v1/credentials", TIMESTAMP, NONCE, bodyHash);
        String sig = HmacSigner.sign(SECRET, sts);

        assertThat(sig).isEqualTo(POST_CREDENTIALS_SIG);
        assertThat(HmacSigner.verify(SECRET, sig, sts)).isTrue();
    }

    @Test
    public void rejectsTamperedMethodPathBodyOrSignature() {
        String bodyHash = HmacSigner.sha256Hex("{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8));
        String tamperedMethod = HmacSigner.stringToSign("PUT", "/v1/credentials", TIMESTAMP, NONCE, bodyHash);
        String tamperedPath = HmacSigner.stringToSign("POST", "/v1/vms", TIMESTAMP, NONCE, bodyHash);
        String tamperedBody = HmacSigner.stringToSign("POST", "/v1/credentials", TIMESTAMP, NONCE, EMPTY_SHA256);

        assertThat(HmacSigner.verify(SECRET, POST_CREDENTIALS_SIG, tamperedMethod)).isFalse();
        assertThat(HmacSigner.verify(SECRET, POST_CREDENTIALS_SIG, tamperedPath)).isFalse();
        assertThat(HmacSigner.verify(SECRET, POST_CREDENTIALS_SIG, tamperedBody)).isFalse();
        assertThat(HmacSigner.verify(SECRET, "not-valid-base64!!!", tamperedBody)).isFalse();
        assertThat(HmacSigner.verify(SECRET, null, tamperedBody)).isFalse();
    }
}
