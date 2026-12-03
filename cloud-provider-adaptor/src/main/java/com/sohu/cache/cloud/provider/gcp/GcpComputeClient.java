package com.sohu.cache.cloud.provider.gcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.GoogleCredentials;
import com.sohu.cache.cloud.provider.ProviderException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * GCP Compute Engine v1 轻量 REST 客户端（§3.9b）：
 * 基于官方 google-auth-library-oauth2-http 自动签名/刷新 OAuth2 Bearer Token，
 * 使用 JDK HttpURLConnection + Jackson 访问 Compute Engine v1 REST API，无 gRPC/Netty/Protobuf 依赖。
 */
public class GcpComputeClient {

    public static final String CODE = "gcp";
    private static final int DEFAULT_TIMEOUT_MS = 20000;

    private final String baseUrl;
    private final String projectId;
    private final String principalEmail;
    private final GoogleCredentials credentials;
    private final int timeoutMs;
    private final ObjectMapper objectMapper;

    public GcpComputeClient(String baseUrl,
                            String projectId,
                            String principalEmail,
                            GoogleCredentials credentials,
                            int timeoutMs) {
        this.baseUrl = trimTrailingSlash(baseUrl == null ? "https://compute.googleapis.com/compute/v1" : baseUrl.trim());
        this.projectId = projectId;
        this.principalEmail = principalEmail;
        this.credentials = credentials;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        this.objectMapper = new ObjectMapper();
    }

    public String getProjectId() {
        return projectId;
    }

    public String getPrincipalEmail() {
        return principalEmail;
    }

    public JsonNode get(String path) {
        return execute("GET", path, null, false, null);
    }

    public JsonNode getOrNull(String path) {
        return execute("GET", path, null, true, null);
    }

    public JsonNode post(String path, Object body) {
        return execute("POST", path, body, false, null);
    }

    /**
     * 使用 Google API 官方支持的 X-HTTP-Method-Override: PATCH 头兼容 JDK HttpURLConnection（无需反射）
     */
    public JsonNode patch(String path, Object body) {
        return execute("POST", path, body, false, "PATCH");
    }

    public JsonNode delete(String path) {
        return execute("DELETE", path, null, false, null);
    }

    public List<JsonNode> getPaginatedItems(String pathWithQuery, int maxPages) {
        List<JsonNode> out = new ArrayList<JsonNode>();
        String pageToken = null;
        int limit = Math.max(1, maxPages);
        for (int page = 0; page < limit; page++) {
            String urlPath = appendPageToken(pathWithQuery, pageToken);
            JsonNode resp = get(urlPath);
            if (resp != null && resp.has("items") && resp.get("items").isArray()) {
                for (JsonNode item : resp.get("items")) {
                    out.add(item);
                }
            }
            pageToken = resp == null ? null : textOrNull(resp.get("nextPageToken"));
            if (isBlank(pageToken)) {
                break;
            }
        }
        return out;
    }

    /**
     * 拉取 GCE aggregated/* 接口（例如 /projects/{project}/aggregated/instances）并按 scope 合并
     */
    public Map<String, List<JsonNode>> getAggregatedItems(String pathWithQuery, String listField, int maxPages) {
        Map<String, List<JsonNode>> out = new LinkedHashMap<String, List<JsonNode>>();
        String pageToken = null;
        int limit = Math.max(1, maxPages);
        for (int page = 0; page < limit; page++) {
            String urlPath = appendPageToken(pathWithQuery, pageToken);
            JsonNode resp = get(urlPath);
            JsonNode itemsNode = resp == null ? null : resp.get("items");
            if (itemsNode != null && itemsNode.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> fields = itemsNode.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    JsonNode scopeBody = entry.getValue();
                    if (scopeBody == null || !scopeBody.has(listField) || !scopeBody.get(listField).isArray()) {
                        continue;
                    }
                    List<JsonNode> bucket = out.computeIfAbsent(entry.getKey(), k -> new ArrayList<JsonNode>());
                    for (JsonNode row : scopeBody.get(listField)) {
                        bucket.add(row);
                    }
                }
            }
            pageToken = resp == null ? null : textOrNull(resp.get("nextPageToken"));
            if (isBlank(pageToken)) {
                break;
            }
        }
        return out;
    }

    private JsonNode execute(String method, String path, Object body, boolean returnNullOn404, String methodOverride) {
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        String fullUrl = baseUrl + normalizedPath;
        HttpURLConnection conn = null;
        try {
            Map<String, List<String>> authHeaders = resolveAuthHeaders(URI.create(fullUrl));
            URL url = new URL(fullUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json");
            if (!isBlank(methodOverride)) {
                conn.setRequestProperty("X-HTTP-Method-Override", methodOverride);
            }
            for (Map.Entry<String, List<String>> h : authHeaders.entrySet()) {
                if (h.getValue() != null && !h.getValue().isEmpty()) {
                    conn.setRequestProperty(h.getKey(), h.getValue().get(0));
                }
            }
            if (body != null) {
                byte[] bytes = objectMapper.writeValueAsBytes(body);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            } else if ("POST".equals(method)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Length", "0");
                try (OutputStream os = conn.getOutputStream()) {
                    os.flush();
                }
            }

            int status = conn.getResponseCode();
            // Compute Engine 只返回 trace context 头（Cloud Storage 的 X-GUploader-UploadID 在此永远不会出现）
            String requestId = conn.getHeaderField("X-Cloud-Trace-Context");
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String rawBody = readAll(stream);

            if (status == 404 && returnNullOn404) {
                return null;
            }
            if (status < 200 || status >= 300) {
                throw parseGcpError(status, rawBody, requestId);
            }
            if (isBlank(rawBody)) {
                return objectMapper.createObjectNode();
            }
            return objectMapper.readTree(rawBody);
        } catch (ProviderException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ProviderException(CODE, "GcpHttpError", "GCP Compute API 调用网络异常: " + ex.getMessage(), null, false, ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private Map<String, List<String>> resolveAuthHeaders(URI uri) {
        if (credentials == null) {
            return Collections.emptyMap();
        }
        try {
            Map<String, List<String>> meta = credentials.getRequestMetadata(uri);
            return meta == null ? Collections.<String, List<String>>emptyMap() : meta;
        } catch (IOException | IllegalStateException ex) {
            throw new ProviderException(CODE, "AuthError",
                    "GCP OAuth2 令牌获取或刷新失败: " + ex.getMessage(), null, false, ex);
        }
    }

    private ProviderException parseGcpError(int httpStatus, String rawBody, String requestId) {
        String errCode = null;
        String errMsg = "GCP Compute API 返回 HTTP " + httpStatus;
        String reason = null;
        if (!isBlank(rawBody)) {
            try {
                JsonNode root = objectMapper.readTree(rawBody);
                JsonNode err = root.path("error");
                if (err.isObject()) {
                    String msg = textOrNull(err.get("message"));
                    if (!isBlank(msg)) {
                        errMsg = "GCP Compute API 返回 HTTP " + httpStatus + ": " + msg;
                    }
                    // 规范状态码（PERMISSION_DENIED / NOT_FOUND / ALREADY_EXISTS ...）作为主错误码
                    String statusStr = textOrNull(err.get("status"));
                    if (!isBlank(statusStr)) {
                        errCode = statusStr;
                    }
                    JsonNode errors = err.get("errors");
                    if (errors != null && errors.isArray() && errors.size() > 0) {
                        String errReason = textOrNull(errors.get(0).get("reason"));
                        if (!isBlank(errReason)) {
                            reason = errReason;
                        }
                    }
                }
            } catch (Exception ignored) {
                // 非 JSON 错误体保留默认 HTTP 状态说明
            }
        }
        if (isBlank(errCode)) {
            // 没有规范状态码时退回厂商 reason，再退回 HTTP 状态码
            errCode = !isBlank(reason) ? reason : ("HTTP_" + httpStatus);
        }
        if (!isBlank(reason) && !errMsg.contains(reason)) {
            errMsg = errMsg + " (reason=" + reason + ")";
        }
        boolean throttling = isThrottlingError(errCode, httpStatus);
        return new ProviderException(CODE, errCode, errMsg, requestId, throttling);
    }

    /**
     * 判断云厂商错误码是否命中给定候选（忽略大小写与下划线差异，兼容 reason 与规范状态码两种写法）
     */
    public static boolean matchesErrorCode(String providerErrorCode, String... candidates) {
        if (providerErrorCode == null || candidates == null) {
            return false;
        }
        String norm = normalizeErrorCode(providerErrorCode);
        for (String candidate : candidates) {
            if (candidate != null && norm.equals(normalizeErrorCode(candidate))) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeErrorCode(String code) {
        return code == null ? "" : code.trim().toLowerCase(Locale.ROOT).replace("_", "");
    }

    public static boolean isThrottlingError(String errorCode, int httpStatus) {
        if (httpStatus == 429 || httpStatus == 503) {
            return true;
        }
        if (isBlank(errorCode)) {
            return false;
        }
        String lower = errorCode.trim().toLowerCase(Locale.ROOT);
        return lower.contains("ratelimitexceeded")
                || lower.contains("quotaexceeded")
                || lower.contains("resource_exhausted")
                || lower.contains("throttl")
                || "backenderror".equals(lower);
    }

    public static String urlEncode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception ex) {
            return value;
        }
    }

    private static String appendPageToken(String pathWithQuery, String pageToken) {
        if (isBlank(pageToken)) {
            return pathWithQuery;
        }
        String sep = pathWithQuery.contains("?") ? "&" : "?";
        return pathWithQuery + sep + "pageToken=" + urlEncode(pageToken);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = stream.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String trimTrailingSlash(String s) {
        String res = s;
        while (res.endsWith("/") && res.length() > 1) {
            res = res.substring(0, res.length() - 1);
        }
        return res;
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String text = node.asText(null);
        return isBlank(text) ? null : text.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
