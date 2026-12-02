package com.sohu.cache.cloud.credential;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 凭证字段脱敏工具（AccessKeyId、ExternalId 与云 ARN 中的账号 ID）
 */
public final class CredentialMasker {

    private static final Pattern ARN_ACCOUNT_PATTERN = Pattern.compile("(::)(\\d{5,16})(:)");

    private CredentialMasker() {
    }

    public static String maskAccessKey(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (value.length() >= 12) {
            return value.substring(0, 4) + "****" + value.substring(value.length() - 4);
        }
        return "****";
    }

    public static String maskExternalId(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (value.length() > 4) {
            return "****" + value.substring(value.length() - 4);
        }
        return "****";
    }

    public static String maskArn(String arn) {
        if (arn == null || arn.isEmpty()) {
            return null;
        }
        Matcher m = ARN_ACCOUNT_PATTERN.matcher(arn);
        if (m.find()) {
            String account = m.group(2);
            String tail = account.substring(account.length() - 4);
            return m.replaceFirst("$1***" + tail + "$3");
        }
        return arn;
    }
}
