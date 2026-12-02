package com.sohu.cache.web.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;

/**
 * cloud-provider-adaptor 客户端 HMAC-SHA256 签名工具。
 * <p>
 * 固定测试向量（与 cloud-provider-adaptor 服务端 HmacSigner 保持完全一致，防止漂移）：
 * <ul>
 *   <li>secret: {@code unit-test-secret-key}</li>
 *   <li>timestamp: {@code 1730419200}, nonce: {@code 11111111-1111-1111-1111-111111111111}</li>
 *   <li>空请求体 SHA-256: {@code e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855}</li>
 *   <li>GET /v1/providers (空体) -&gt; {@code KchSw5A6YhLqoyuYfjOFn/5xfVDv9PUDy6WJQqeST2Y=}</li>
 *   <li>POST /v1/credentials ({"name":"x"}) -&gt; {@code LpEOP9kXKAGd3C1/CH02fMXv2nMJnu00jSGzpC40C2U=}</li>
 * </ul>
 */
public final class HmacSigner {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();

    private HmacSigner() {
    }

    public static String stringToSign(String method, String path, String timestamp, String nonce, String bodySha256Hex) {
        String normalizedMethod = method == null ? "" : method.toUpperCase(Locale.ROOT);
        String normalizedPath = path == null ? "" : path;
        return normalizedMethod + "\n" + normalizedPath + "\n" + timestamp + "\n" + nonce + "\n" + bodySha256Hex;
    }

    public static String sha256Hex(byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(body == null ? new byte[0] : body);
            return toLowerHex(hash);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("初始化 SHA-256 摘要失败", ex);
        }
    }

    public static String sign(String secretKey, String stringToSign) {
        return Base64.getEncoder().encodeToString(hmacSha256(secretKey, stringToSign));
    }

    public static boolean verify(String secretKey, String providedSignature, String stringToSign) {
        if (secretKey == null || providedSignature == null || stringToSign == null) {
            return false;
        }
        byte[] providedBytes;
        try {
            providedBytes = Base64.getDecoder().decode(providedSignature);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        byte[] expectedBytes = hmacSha256(secretKey, stringToSign);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }

    private static byte[] hmacSha256(String secretKey, String stringToSign) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("计算 HMAC-SHA256 签名失败", ex);
        }
    }

    private static String toLowerHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX_CHARS[v >>> 4];
            out[i * 2 + 1] = HEX_CHARS[v & 0x0F];
        }
        return new String(out);
    }
}
