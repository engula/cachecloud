package com.sohu.cache.web.util;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * HmacSigner 客户端单元测试：验证与 cloud-provider-adaptor 服务端共享的固定签名向量
 */
public class HmacSignerTest {

    private static final String SECRET = "unit-test-secret-key";
    private static final String TIMESTAMP = "1730419200";
    private static final String NONCE = "11111111-1111-1111-1111-111111111111";

    @Test
    public void matchesSharedGetVector() {
        String bodyHash = HmacSigner.sha256Hex(new byte[0]);
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", bodyHash);

        String sts = HmacSigner.stringToSign("GET", "/v1/providers", TIMESTAMP, NONCE, bodyHash);
        String sig = HmacSigner.sign(SECRET, sts);
        assertEquals("KchSw5A6YhLqoyuYfjOFn/5xfVDv9PUDy6WJQqeST2Y=", sig);
        assertTrue(HmacSigner.verify(SECRET, sig, sts));
    }

    @Test
    public void matchesSharedPostVector() {
        byte[] body = "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        String bodyHash = HmacSigner.sha256Hex(body);
        assertEquals("0229d37e33daae149bf40543a5ce1db4459d10f830d5139279aa2bfd5f6485a1", bodyHash);

        String sts = HmacSigner.stringToSign("POST", "/v1/credentials", TIMESTAMP, NONCE, bodyHash);
        String sig = HmacSigner.sign(SECRET, sts);
        assertEquals("LpEOP9kXKAGd3C1/CH02fMXv2nMJnu00jSGzpC40C2U=", sig);
        assertTrue(HmacSigner.verify(SECRET, sig, sts));
    }

    @Test
    public void rejectsTamperedSignature() {
        String bodyHash = HmacSigner.sha256Hex(new byte[0]);
        String sts = HmacSigner.stringToSign("GET", "/v1/providers", TIMESTAMP, NONCE, bodyHash);
        assertFalse(HmacSigner.verify(SECRET, "invalid-sig", sts));
    }
}
