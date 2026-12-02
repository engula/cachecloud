package com.sohu.cache.cloud.crypto;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 基于 AES-256-GCM 的凭证加解密实现。
 * 密文格式: v1:Base64(12字节随机IV || 密文 || 16字节认证标签)
 */
@Component
public class AesGcmCredentialCipher implements CredentialCipher {

    private static final String PREFIX = "v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / 8;
    private static final int KEY_BYTES = 32;

    private final CpaProperties properties;
    private final SecureRandom secureRandom = new SecureRandom();
    private volatile SecretKeySpec cachedKey;

    @Autowired
    public AesGcmCredentialCipher(CpaProperties properties) {
        this.properties = properties;
    }

    public AesGcmCredentialCipher(String base64Key) {
        this.properties = null;
        this.cachedKey = buildKey(base64Key);
    }

    @Override
    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, resolveKey(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherBytes = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[IV_LENGTH + cipherBytes.length];
            System.arraycopy(iv, 0, combined, 0, IV_LENGTH);
            System.arraycopy(cipherBytes, 0, combined, IV_LENGTH, cipherBytes.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException ex) {
            throw new CpaException(ErrorCode.INTERNAL_ERROR, "凭证加密失败", ex);
        }
    }

    @Override
    public String decrypt(String stored) {
        if (stored == null) {
            return null;
        }
        if (!stored.startsWith(PREFIX)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "密文格式无效");
        }
        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
        } catch (IllegalArgumentException ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "密文损坏");
        }
        if (combined.length < IV_LENGTH + TAG_BYTES) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "密文损坏");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, resolveKey(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] plainBytes = cipher.doFinal(combined, IV_LENGTH, combined.length - IV_LENGTH);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "密文损坏");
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
        if (keyBytes.length != KEY_BYTES) {
            throw new IllegalStateException("配置项 cpa.credential.encrypt-key 解码后长度必须为 32 字节");
        }
        return new SecretKeySpec(keyBytes, "AES");
    }
}
