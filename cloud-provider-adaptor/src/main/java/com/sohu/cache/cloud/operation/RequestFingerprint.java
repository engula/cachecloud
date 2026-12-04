package com.sohu.cache.cloud.operation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.security.HmacSigner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 创建类请求的「请求指纹」工具：
 * <p>
 * 指纹写在 {@code cloud_operation.request_json} 里，用于在重复请求时识别「这其实是同一个创建意图」，
 * 从而复用已有操作而不是在云上再创建一个资源。指纹只由请求参数派生，不含任何秘密。
 */
public final class RequestFingerprint {

    /** {@code cloud_operation.request_json} 中承载指纹的字段名 */
    public static final String FIELD = "requestFingerprint";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RequestFingerprint() {
    }

    /**
     * 基于规范化参数计算请求指纹：键排序、值去首尾空白后拼接，再取 SHA-256 十六进制摘要。
     * 因此参数完全相同的两个请求必然得到同一个指纹，任意一个参数不同则指纹不同。
     */
    public static String compute(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        List<String> keys = new ArrayList<String>(params.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            Object value = params.get(key);
            sb.append(key).append('=')
                    .append(value == null ? "" : String.valueOf(value).trim())
                    .append(';');
        }
        return sha256Hex(sb.toString());
    }

    /**
     * 从 {@code cloud_operation.request_json} 中取出请求指纹；取不到（无该字段 / 非法 JSON）返回 null
     */
    public static String extract(String requestJson) {
        if (requestJson == null || requestJson.trim().isEmpty()) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(requestJson);
            JsonNode node = root.path(FIELD);
            if (node.isMissingNode() || node.isNull()) {
                return null;
            }
            String value = node.asText();
            return value == null || value.isEmpty() ? null : value;
        } catch (IOException ex) {
            return null;
        }
    }

    private static String sha256Hex(String material) {
        return HmacSigner.sha256Hex(material.getBytes(StandardCharsets.UTF_8));
    }
}
