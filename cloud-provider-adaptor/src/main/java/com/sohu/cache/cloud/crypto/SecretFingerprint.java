package com.sohu.cache.cloud.crypto;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

/**
 * 不可逆凭证指纹计算器，用于在不解密比对的情况下检测重复凭证。
 * 算法: lowerHex(HMAC-SHA256(masterKey, providerCode|authType|discriminator))
 */
@Component
public class SecretFingerprint {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();

    private final CpaProperties properties;
    private volatile SecretKeySpec cachedKey;

    @Autowired
    public SecretFingerprint(CpaProperties properties) {
        this.properties = properties;
    }

    public SecretFingerprint(String base64Key) {
        this.properties = null;
        this.cachedKey = buildKey(base64Key);
    }

    public String of(String providerCode, String authType, String discriminator) {
        if (providerCode == null || authType == null || discriminator == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "计算凭证指纹的参数不能为空");
        }
        String payload = providerCode + "|" + authType + "|" + discriminator;
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(resolveKey());
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return toLowerHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new CpaException(ErrorCode.INTERNAL_ERROR, "计算凭证指纹失败", ex);
        }
    }

    private SecretKeySpec resolveKey() {
        SecretKeySpec key = cachedKey;
        if (key == null) {
            synchronized (this) {
                key = cachedKey;
                if (key == null) {
                    String raw = properties == null ? null : properties.getCredential().getEncryptKey();
                    key = buildKey(raw);
                    cachedKey = key;
                }
            }
        }
        return key;
    }

    private static SecretKeySpec buildKey(String base64Key) {
        if (base64Key == null || base64Key.trim().isEmpty()) {
            throw new IllegalStateException("缺少配置项 cpa.credential.encrypt-key");
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("配置项 cpa.credential.encrypt-key 不是合法的 Base64 编码");
        }
        if (keyBytes.length != 32) {
            throw new IllegalStateException("配置项 cpa.credential.encrypt-key 解码后长度必须为 32 字节");
        }
        return new SecretKeySpec(keyBytes, HMAC_SHA256);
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
