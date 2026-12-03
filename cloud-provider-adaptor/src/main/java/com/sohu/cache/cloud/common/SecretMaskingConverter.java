package com.sohu.cache.cloud.common;

import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

import java.util.regex.Pattern;

/**
 * Logback 日志脱敏转换器（M6.5 / 设计 §10）：
 * 在所有日志输出前对密钥字段（JSON、带引号或无引号键值对、HTTP Header、AWS SigV4 Signature、敏感环境变量）、
 * 云厂商 AK 前缀（AKIA/ASIA/LTAI/STS.）及 PEM 私钥块进行统一脱敏。
 */
public class SecretMaskingConverter extends MessageConverter {

    private static final String REDACTED = "***REDACTED***";

    /** 敏感字段名核心词：出现在键名中即视为敏感（覆盖驼峰、下划线与短横线三种写法） */
    private static final String SENSITIVE_NAME_CORE =
            "secret|token|password|passwd|passphrase|private[-_]?key|encrypt[-_]?key"
                    + "|signature|authorization|user[-_]?data";

    /**
     * 通用敏感键名：形如 xxxSecret / xxx_secret / xxx-secret / x-amz-security-token 的字段名，
     * 键名中只要包含核心词即整体脱敏，避免只列举固定名单造成遗漏。
     * 单独的 token 键名除外：GCP SA JSON 的 token 字段交由 OAuth 令牌规则处理并保留其专用占位符。
     */
    private static final String GENERIC_SECRET_KEY_NAME =
            "(?!(?:token)(?![A-Za-z0-9_-]))"
                    + "(?:[A-Za-z0-9]+[-_])*[A-Za-z0-9]*(?:" + SENSITIVE_NAME_CORE + ")[A-Za-z0-9]*(?:[-_][A-Za-z0-9]+)*";

    private static final String SECRET_KEY_NAMES =
            "accessKeySecret|secretKey|securityToken|sessionToken|sshPassword|sshPrivateKey"
                    + "|private_key|encryptKey|userData|x-cpa-signature|authorization|signature"
                    + "|CPA_CREDENTIAL_ENCRYPT_KEY|CPA_CLIENT_CACHECLOUD_WEB_SECRET"
                    + "|CPA_BOOTSTRAP_SSH_PASSWORD|CPA_DB_PASSWORD"
                    + "|(?:" + GENERIC_SECRET_KEY_NAME + ")";

    /** JSON 字符串形式："accessKeySecret": "..." 或 GCP SA JSON "private_key": "..." */
    private static final Pattern JSON_SECRET_PATTERN = Pattern.compile(
            "(?i)(\"(?:" + SECRET_KEY_NAMES + ")\"\\s*:\\s*\")([^\"]*)(\")");

    /** 带引号的键值对形式：accessKeySecret='...' 或 sshPassword="..." */
    private static final Pattern QUOTED_KV_SECRET_PATTERN = Pattern.compile(
            "(?i)((?:" + SECRET_KEY_NAMES + ")\\s*[=:]\\s*)(['\"])([^'\"]*)(\\2)");

    /** 无引号键值对 / HTTP Header 形式：accessKeySecret=xxx、Authorization: Bearer xxx 或 SigV4 Signature=xxx */
    private static final Pattern KV_SECRET_PATTERN = Pattern.compile(
            "(?i)((?:" + SECRET_KEY_NAMES + ")\\s*[=:]\\s*)(?:Bearer\\s+|Basic\\s+)?([^\\s,;}\\]&\"']+)");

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
        result = JSON_SECRET_PATTERN.matcher(result).replaceAll("$1" + REDACTED + "$3");
        result = QUOTED_KV_SECRET_PATTERN.matcher(result).replaceAll("$1$2" + REDACTED + "$4");
        result = KV_SECRET_PATTERN.matcher(result).replaceAll("$1" + REDACTED);
        result = CLOUD_AK_PATTERN.matcher(result).replaceAll("***REDACTED_AK***");
        result = GCP_OAUTH_TOKEN_PATTERN.matcher(result).replaceAll("***REDACTED_OAUTH_TOKEN***");
        return result;
    }
}
