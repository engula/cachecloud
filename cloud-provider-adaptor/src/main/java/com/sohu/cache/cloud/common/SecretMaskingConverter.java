package com.sohu.cache.cloud.common;

import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

import java.util.regex.Pattern;

/**
 * Logback 日志脱敏转换器（M6.5 / 设计 §10）：
 * 在所有日志输出前对密钥字段（accessKeySecret、secretKey、securityToken、sshPassword、userData、
 * X-CPA-Signature、Authorization、encryptKey）、云厂商 AK 前缀（AKIA/ASIA/LTAI/STS.）及 PEM 私钥块进行统一脱敏。
 */
public class SecretMaskingConverter extends MessageConverter {

    private static final String REDACTED = "***REDACTED***";

    /** JSON 字符串形式："accessKeySecret": "..." */
    private static final Pattern JSON_SECRET_PATTERN = Pattern.compile(
            "(?i)(\"(?:accessKeySecret|secretKey|securityToken|sessionToken|sshPassword|sshPrivateKey|encryptKey|userData|x-cpa-signature|authorization)\"\\s*:\\s*\")([^\"]*)(\")");

    /** 键值对 / HTTP Header 形式：accessKeySecret=xxx 或 Authorization: Bearer xxx */
    private static final Pattern KV_SECRET_PATTERN = Pattern.compile(
            "(?i)((?:accessKeySecret|secretKey|securityToken|sessionToken|sshPassword|sshPrivateKey|encryptKey|userData|X-CPA-Signature|Authorization|CPA_CREDENTIAL_ENCRYPT_KEY)\\s*[=:]\\s*)(?:Bearer\\s+|Basic\\s+)?([^\\s,;}\\]&\"']+)");

    /** AWS / Aliyun AccessKeyId 特征串 */
    private static final Pattern CLOUD_AK_PATTERN = Pattern.compile(
            "\\b((?:AKIA|ASIA)[0-9A-Z]{16}|(?:LTAI|STS\\.)[0-9A-Za-z]{12,32})\\b");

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
        result = KV_SECRET_PATTERN.matcher(result).replaceAll("$1" + REDACTED);
        result = CLOUD_AK_PATTERN.matcher(result).replaceAll("***REDACTED_AK***");
        return result;
    }
}
