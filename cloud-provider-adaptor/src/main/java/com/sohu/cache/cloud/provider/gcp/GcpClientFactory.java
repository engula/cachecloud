package com.sohu.cache.cloud.provider.gcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ImpersonatedCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.CredentialClientRegistry;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * GCP 客户端工厂（§3.9b）：
 * 支持 4 类认证模式：
 * - AK_SK：Service Account JSON（ServiceAccountCredentials）
 * - STS_TOKEN：OAuth2 短期 Access Token（AccessToken）
 * - ASSUME_ROLE：跨项目 Service Account Impersonation（ImpersonatedCredentials，支持 STORED / RUNTIME）
 * - RUNTIME_IDENTITY：GCE 元数据 / Workload Identity / ADC（GoogleCredentials.getApplicationDefault）
 * 统一按 (credentialId, cacheKey) 缓存 GcpComputeClient 至 CredentialClientRegistry。
 */
@Component
public class GcpClientFactory {

    public static final String COMPUTE_SCOPE = "https://www.googleapis.com/auth/compute";
    public static final String CLOUD_PLATFORM_SCOPE = "https://www.googleapis.com/auth/cloud-platform";
    public static final String GCP_METADATA_PROJECT_URL = "http://metadata.google.internal/computeMetadata/v1/project/project-id";
    private static final String DEFAULT_REGION = "us-central1";
    private static final int MIN_IMPERSONATION_LIFETIME_SECONDS = 300;
    private static final int MAX_IMPERSONATION_LIFETIME_SECONDS = 3600;
    private static final int METADATA_TIMEOUT_MS = 1000;

    private final CredentialClientRegistry clientRegistry;
    private final CpaProperties properties;
    private final DefaultCredentialsLoader defaultCredentialsLoader;
    private final Supplier<String> metadataProjectIdLoader;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public GcpClientFactory(CredentialClientRegistry clientRegistry, CpaProperties properties) {
        this(clientRegistry, properties, GoogleCredentials::getApplicationDefault, GcpClientFactory::fetchProjectIdFromMetadata);
    }

    GcpClientFactory(CredentialClientRegistry clientRegistry,
                     CpaProperties properties,
                     DefaultCredentialsLoader defaultCredentialsLoader) {
        this(clientRegistry, properties, defaultCredentialsLoader, () -> null);
    }

    GcpClientFactory(CredentialClientRegistry clientRegistry,
                     CpaProperties properties,
                     DefaultCredentialsLoader defaultCredentialsLoader,
                     Supplier<String> metadataProjectIdLoader) {
        this.clientRegistry = clientRegistry;
        this.properties = properties == null ? new CpaProperties() : properties;
        this.defaultCredentialsLoader = defaultCredentialsLoader;
        this.metadataProjectIdLoader = metadataProjectIdLoader == null ? () -> null : metadataProjectIdLoader;
    }

    public GcpComputeClient computeClient(CloudCredential credential) {
        requireCredential(credential);
        if (credential.getId() == null) {
            return createComputeClient(credential);
        }
        String cacheKey = CredentialClientRegistry.cacheKeyOf(credential);
        return clientRegistry.get(credential.getId(), cacheKey, "gcp-compute",
                GcpComputeClient.class, () -> createComputeClient(credential));
    }

    public String defaultRegion() {
        String r = properties.getProvider().getGcp().getDefaultRegion();
        return isBlank(r) ? DEFAULT_REGION : r.trim();
    }

    GcpComputeClient createComputeClient(CloudCredential credential) {
        GoogleCredentials googleCredentials = buildGoogleCredentials(credential);
        String projectId = resolveProjectId(credential, googleCredentials);
        String principalEmail = resolvePrincipalEmail(credential, googleCredentials);
        String baseUrl = properties.getProvider().getGcp().getComputeBaseUrl();
        int timeoutMs = properties.getProvider().getDefaultTimeoutMs();
        return new GcpComputeClient(baseUrl, projectId, principalEmail, googleCredentials, timeoutMs);
    }

    /**
     * 按认证模式构造 GoogleCredentials（包内可见便于单元测试验证不触发外网）
     */
    GoogleCredentials buildGoogleCredentials(CloudCredential credential) {
        requireCredential(credential);
        CredentialAuthType authType = credential.getAuthType();
        if (authType == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP 凭证认证模式不能为空");
        }
        List<String> computeScopes = Collections.singletonList(COMPUTE_SCOPE);
        if (authType == CredentialAuthType.AK_SK) {
            ServiceAccountCredentials sa = parseServiceAccountCredentials(credential.getAccessKeySecret());
            return sa.createScoped(computeScopes);
        }
        if (authType == CredentialAuthType.STS_TOKEN) {
            if (isBlank(credential.getSecurityToken())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "GCP STS_TOKEN 凭证缺少 OAuth2 securityToken");
            }
            // 静态 OAuth2 Token 不可刷新：expiration 传 null 禁止内部提前 5 分钟触发 refreshAccessToken() 抛 IllegalStateException（由 CredentialService 统一执行过期守卫）
            return GoogleCredentials.create(new AccessToken(credential.getSecurityToken().trim(), null));
        }
        if (authType == CredentialAuthType.ASSUME_ROLE) {
            if (isBlank(credential.getRoleArn())) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "GCP ASSUME_ROLE 凭证缺少目标 Service Account 邮箱 (roleArn)");
            }
            GoogleCredentials source;
            if (credential.isBaseFromRuntime()) {
                source = loadDefaultCredentials().createScoped(Collections.singletonList(CLOUD_PLATFORM_SCOPE));
            } else {
                source = parseServiceAccountCredentials(credential.getAccessKeySecret())
                        .createScoped(Collections.singletonList(CLOUD_PLATFORM_SCOPE));
            }
            int lifetime = resolveImpersonationLifetime(credential.getRoleSessionDurationSeconds());
            return ImpersonatedCredentials.create(
                    source,
                    credential.getRoleArn().trim(),
                    null,
                    computeScopes,
                    lifetime);
        }
        if (authType == CredentialAuthType.RUNTIME_IDENTITY) {
            return loadDefaultCredentials().createScoped(computeScopes);
        }
        throw new CpaException(ErrorCode.INVALID_PARAM, "GCP 不支持的认证模式: " + authType);
    }

    String resolveProjectId(CloudCredential credential, GoogleCredentials googleCredentials) {
        // 1. 优先读取 extra.projectId / extra.project_id
        Map<String, Object> extra = credential.getExtra();
        if (extra != null) {
            Object p = extra.get("projectId");
            if (p == null) {
                p = extra.get("project_id");
            }
            if (p != null && !isBlank(String.valueOf(p))) {
                return String.valueOf(p).trim();
            }
        }
        // 2. ASSUME_ROLE 目标 SA 邮箱中提取目标项目（<sa>@<project>.iam.gserviceaccount.com）
        if (credential.getAuthType() == CredentialAuthType.ASSUME_ROLE && !isBlank(credential.getRoleArn())) {
            String fromSa = projectFromSaEmail(credential.getRoleArn().trim());
            if (!isBlank(fromSa)) {
                return fromSa;
            }
        }
        // 3. ServiceAccountCredentials 内嵌 project_id
        if (googleCredentials instanceof ServiceAccountCredentials) {
            String saProj = ((ServiceAccountCredentials) googleCredentials).getProjectId();
            if (!isBlank(saProj)) {
                return saProj.trim();
            }
        }
        // 4. 从 accessKeySecret JSON 解析 project_id（兜底）
        if (!isBlank(credential.getAccessKeySecret())) {
            try {
                JsonNode node = objectMapper.readTree(credential.getAccessKeySecret());
                String proj = node.path("project_id").asText(null);
                if (!isBlank(proj)) {
                    return proj.trim();
                }
            } catch (Exception ignored) {
                // ignore non-json
            }
        }
        // 5. quotaProjectId 回退（ADC / UserCredentials）
        if (googleCredentials != null && !isBlank(googleCredentials.getQuotaProjectId())) {
            return googleCredentials.getQuotaProjectId().trim();
        }
        // 6. RUNTIME_IDENTITY 环境变量及 GCE Metadata Server 回退
        String envProj = System.getenv("GOOGLE_CLOUD_PROJECT");
        if (isBlank(envProj)) {
            envProj = System.getenv("GCLOUD_PROJECT");
        }
        if (!isBlank(envProj)) {
            return envProj.trim();
        }
        if (credential.getAuthType() == CredentialAuthType.RUNTIME_IDENTITY) {
            String metaProj = metadataProjectIdLoader.get();
            if (!isBlank(metaProj)) {
                return metaProj.trim();
            }
        }
        throw new CpaException(ErrorCode.INVALID_PARAM,
                "GCP 凭证缺少 projectId（请在 extraJson 中配置 {\"projectId\":\"...\"} 或使用含 project_id 的 Service Account JSON）");
    }

    String resolvePrincipalEmail(CloudCredential credential, GoogleCredentials googleCredentials) {
        if (credential.getAuthType() == CredentialAuthType.ASSUME_ROLE && !isBlank(credential.getRoleArn())) {
            return credential.getRoleArn().trim();
        }
        if (googleCredentials instanceof ServiceAccountCredentials) {
            String email = ((ServiceAccountCredentials) googleCredentials).getClientEmail();
            if (!isBlank(email)) {
                return email.trim();
            }
        }
        if (!isBlank(credential.getAccessKeyId())) {
            return credential.getAccessKeyId().trim();
        }
        return credential.getAuthType() == CredentialAuthType.RUNTIME_IDENTITY ? "runtime-adc" : "oauth2-token";
    }

    private ServiceAccountCredentials parseServiceAccountCredentials(String saJson) {
        if (isBlank(saJson)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP 凭证缺少 Service Account JSON (accessKeySecret)");
        }
        try {
            return ServiceAccountCredentials.fromStream(
                    new ByteArrayInputStream(saJson.trim().getBytes(StandardCharsets.UTF_8)));
        } catch (IOException ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP Service Account JSON 无效，请检查 JSON 结构与私钥格式");
        }
    }

    static String fetchProjectIdFromMetadata() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(GCP_METADATA_PROJECT_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(METADATA_TIMEOUT_MS);
            conn.setReadTimeout(METADATA_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestProperty("Metadata-Flavor", "Google");
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                return null;
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[512];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                String value = new String(out.toByteArray(), StandardCharsets.UTF_8).trim();
                return value.isEmpty() ? null : value;
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private GoogleCredentials loadDefaultCredentials() {
        try {
            GoogleCredentials creds = defaultCredentialsLoader.load();
            if (creds == null) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "无法获取 GCP 运行时默认凭证 (ADC / GCE Metadata)");
            }
            return creds;
        } catch (IOException ex) {
            throw new CpaException(ErrorCode.INVALID_PARAM,
                    "加载 GCP 运行时默认凭证 (ADC / GCE Metadata) 失败: " + ex.getMessage());
        }
    }

    private int resolveImpersonationLifetime(Integer requested) {
        int defaultDuration = properties.getCredential().getDefaultRoleDurationSeconds();
        int val = (requested == null || requested <= 0)
                ? (defaultDuration > 0 ? defaultDuration : MAX_IMPERSONATION_LIFETIME_SECONDS)
                : requested;
        if (val < MIN_IMPERSONATION_LIFETIME_SECONDS) {
            return MIN_IMPERSONATION_LIFETIME_SECONDS;
        }
        return Math.min(val, MAX_IMPERSONATION_LIFETIME_SECONDS);
    }

    static String projectFromSaEmail(String saEmail) {
        int at = saEmail.indexOf('@');
        int suffix = saEmail.indexOf(".iam.gserviceaccount.com");
        if (at >= 0 && suffix > at + 1) {
            return saEmail.substring(at + 1, suffix);
        }
        return null;
    }

    private static void requireCredential(CloudCredential credential) {
        if (credential == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP 凭证不能为空");
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    @FunctionalInterface
    interface DefaultCredentialsLoader {
        GoogleCredentials load() throws IOException;
    }
}
