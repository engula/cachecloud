# `com.sohu.cache.cloud.crypto`

云凭证静态加密与不可逆查重指纹。

## 类清单
- `CredentialCipher` — 可插拔凭证加解密接口（预留 KMS/Vault 扩展点）。
- `AesGcmCredentialCipher` — AES-256-GCM 实现，每次加密生成 12 字节随机 IV、128 位认证标签，存储格式 `v1:` + Base64(iv || ciphertext || tag)，解密失败统一抛出 `CpaException(INVALID_PARAM)`。
- `SecretFingerprint` — 使用主密钥计算 `HMAC-SHA256(provider|authType|discriminator)` 的 64 位小写十六进制指纹，供 `CredentialService` 查重。
