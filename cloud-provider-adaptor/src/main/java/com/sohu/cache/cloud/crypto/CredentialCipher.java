package com.sohu.cache.cloud.crypto;

/**
 * 云凭证静态加解密接口（保留接口以便后续替换为 KMS/Vault 实现）
 */
public interface CredentialCipher {

    String encrypt(String plain);

    String decrypt(String stored);
}
