package com.sohu.cache.cloud.common;

import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

import java.util.regex.Pattern;

/**
 * Logback 日志脱敏转换器（M6.5 / 设计 §10）：
 * 在所有日志输出前对密钥字段（JSON、带引号或无引号键值对、HTTP Header、AWS SigV4 Signature、敏感环境变量）、
 * 云厂商 AK 前缀（AKIA/ASIA/LTAI/STS.）及 PEM 私钥块进行统一脱敏。
 *
 * <p>敏感键名采用显式清单而非“键名包含敏感核心词”的通用规则：通用规则需要在每个偏移量上回溯，
 * 单条日志的脱敏开销为 O(N²)，长日志会拖慢日志写入。清单内每项都是固定字符串，
 * 匹配代价与日志长度成正比。</p>
 */
public class SecretMaskingConverter extends MessageConverter {

    private static final String REDACTED = "***REDACTED***";

    /**
     * 敏感键名清单（大小写不敏感）：覆盖各云厂商与框架常见的密钥、令牌、口令、私钥、加密密钥与鉴权字段。
     * 同名不同写法的下划线/短横线/驼峰变体都需显式列出。
     */
    private static final String SENSITIVE_KEY_NAMES =
            // 密钥
            "secret|secretKey|secret_key|secret-key"
                    + "|secretAccessKey|secret_access_key|secret-access-key"
                    + "|awsSecretAccessKey|aws_secret_access_key"
                    + "|clientSecret|client_secret|client-secret"
                    + "|secretValue|secret_value|secret-value"
                    + "|accessKeySecret|access_key_secret"
                    // 令牌
                    + "|token|accessToken|access_token|access-token"
                    + "|refreshToken|refresh_token|refresh-token"
                    + "|idToken|id_token|id-token"
                    + "|sessionToken|session_token|session-token"
                    + "|securityToken|security_token|security-token"
                    + "|x-amz-security-token|x-amz-security_token"
                    + "|stsToken|sts_token|authToken|auth_token"
                    + "|bearerToken|bearer_token|oauthToken|oauth_token"
                    + "|apiToken|api_token|apiKey|api_key"
                    + "|clientToken|client_token|credentialSecret|credential_secret"
                    + "|accessSecret|access_secret"
                    // 口令
                    + "|password|passwd|passphrase"
                    + "|sshPassword|ssh_password|ssh-password"
                    + "|dbPassword|db_password|adminPassword|rootPassword|userPassword"
                    + "|masterPassword|master_password|keyPassword|key_password"
                    + "|keyStorePassword|key_store_password"
                    // 私钥与加密密钥
                    + "|privateKey|private_key|private-key|sshPrivateKey|ssh_private_key"
                    + "|encryptKey|encrypt_key|encrypt-key|encryptionKey|encryption_key"
                    + "|serviceAccountKey|service_account_key"
                    // 签名与鉴权
                    + "|signature|x-cpa-signature|authorization"
                    // 启动用户数据（可能内嵌口令）
                    + "|userData|user_data|user-data"
                    // 敏感环境变量
                    + "|CPA_CREDENTIAL_ENCRYPT_KEY|CPA_CLIENT_CACHECLOUD_WEB_SECRET"
                    + "|CPA_BOOTSTRAP_SSH_PASSWORD|CPA_DB_PASSWORD";

    /** 已脱敏的占位符不再二次处理，避免把 OAuth 令牌占位符覆盖成普通占位符 */
    private static final String NOT_REDACTED = "(?!\\*\\*\\*)";

    /** JSON 字符串形式："accessKeySecret": "..." 或 GCP SA JSON "private_key": "..." */
    private static final Pattern JSON_SECRET_PATTERN = Pattern.compile(
            "(?i)(\"(?:" + SENSITIVE_KEY_NAMES + ")\"\\s*:\\s*\")" + NOT_REDACTED + "([^\"]*)(\")");

    /** 带引号的键值对形式：accessKeySecret='...' 或 sshPassword="..." */
    private static final Pattern QUOTED_KV_SECRET_PATTERN = Pattern.compile(
            "(?i)((?:" + SENSITIVE_KEY_NAMES + ")\\s*[=:]\\s*)(['\"])" + NOT_REDACTED + "([^'\"]*)(\\2)");

    /**
     * 无引号键值对 / HTTP Header 形式：accessKeySecret=xxx、Authorization: Bearer xxx 或 SigV4 Signature=xxx。
     * 鉴权前缀用占有量词绑定，避免回溯到“无前缀”分支把已脱敏的占位符当成普通值再次覆盖。
     */
    private static final Pattern KV_SECRET_PATTERN = Pattern.compile(
            "(?i)((?:" + SENSITIVE_KEY_NAMES + ")\\s*[=:]\\s*)((?:Bearer\\s+|Basic\\s+)?+"
                    + NOT_REDACTED + "[^\\s,;}\\]&\"']+)");

    /** AWS / Aliyun AccessKeyId 特征串 */
    private static final Pattern CLOUD_AK_PATTERN = Pattern.compile(
            "\\b((?:AKIA|ASIA)[0-9A-Z]{16}|(?:LTAI|STS\\.)[0-9A-Za-z]{12,32})\\b");

    /** GCP OAuth2 Access Token 特征串 (ya29.*，不加尾部 \b 避免以 '-' 或 '.' 结尾时漏脱敏) */
    private static final Pattern GCP_OAUTH_TOKEN_PATTERN = Pattern.compile(
            "\\bya29\\.[0-9A-Za-z._-]{20,}");

    /** PEM 私钥块 */
    private static final Pattern PEM_PRIVATE_KEY_PATTERN = Pattern.compile(
            "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----");

    @Override
    public String convert(ILoggingEvent event) {
        String formatted = super.convert(event);
        return mask(formatted);
    }

    public static String mask(String message) {
        if (message == null || message.isEmpty()) {
            return message;
        }
        String result = PEM_PRIVATE_KEY_PATTERN.matcher(message).replaceAll("***REDACTED_PRIVATE_KEY***");
        // OAuth 令牌先脱敏：键名规则随后遇到已脱敏的值会跳过，从而保留专用占位符
        result = GCP_OAUTH_TOKEN_PATTERN.matcher(result).replaceAll("***REDACTED_OAUTH_TOKEN***");
        result = JSON_SECRET_PATTERN.matcher(result).replaceAll("$1" + REDACTED + "$3");
        result = QUOTED_KV_SECRET_PATTERN.matcher(result).replaceAll("$1$2" + REDACTED + "$4");
        result = KV_SECRET_PATTERN.matcher(result).replaceAll("$1" + REDACTED);
        result = CLOUD_AK_PATTERN.matcher(result).replaceAll("***REDACTED_AK***");
        return result;
    }
}
