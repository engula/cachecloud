package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.config.CpaProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;

/**
 * 宿主机云元数据探测器（§3.16）：
 * 支持阿里云 (100.100.100.200)、AWS IMDSv2 (169.254.169.254) 与 GCP Metadata Server (metadata.google.internal)，默认 1s 超时，任何异常永不向外抛出。
 */
@Component
public class InstanceMetadataDetector {

    private static final Logger log = LoggerFactory.getLogger(InstanceMetadataDetector.class);

    public static final String ALIYUN_BASE = "http://100.100.100.200/latest/meta-data";
    public static final String AWS_TOKEN_URL = "http://169.254.169.254/latest/api/token";
    public static final String AWS_BASE = "http://169.254.169.254/latest/meta-data";
    public static final String GCP_BASE = "http://metadata.google.internal/computeMetadata/v1";

    private final CpaProperties properties;
    private final MetadataHttpClient httpClient;

    @Autowired
    public InstanceMetadataDetector(CpaProperties properties) {
        this(properties, new UrlConnectionMetadataHttpClient());
    }

    public InstanceMetadataDetector(CpaProperties properties, MetadataHttpClient httpClient) {
        this.properties = properties == null ? new CpaProperties() : properties;
        this.httpClient = httpClient;
    }

    public Optional<DetectedMetadata> detect(String declaredProviderCode) {
        if ("docker".equalsIgnoreCase(declaredProviderCode) || "mock".equalsIgnoreCase(declaredProviderCode)) {
            return Optional.empty();
        }
        int timeoutMs = Math.max(200, properties.getNetwork().getMetadataTimeoutMs());
        if ("aliyun".equalsIgnoreCase(declaredProviderCode)) {
            return detectAliyun(timeoutMs);
        }
        if ("aws".equalsIgnoreCase(declaredProviderCode)) {
            return detectAws(timeoutMs);
        }
        if ("gcp".equalsIgnoreCase(declaredProviderCode)) {
            return detectGcp(timeoutMs);
        }
        Optional<DetectedMetadata> aliyun = detectAliyun(timeoutMs);
        if (aliyun.isPresent()) {
            return aliyun;
        }
        Optional<DetectedMetadata> aws = detectAws(timeoutMs);
        if (aws.isPresent()) {
            return aws;
        }
        return detectGcp(timeoutMs);
    }

    Optional<DetectedMetadata> detectAliyun(int timeoutMs) {
        try {
            String vpcId = fetchText("GET", ALIYUN_BASE + "/vpc-id", Collections.<String, String>emptyMap(), timeoutMs);
            String regionId = fetchText("GET", ALIYUN_BASE + "/region-id", Collections.<String, String>emptyMap(), timeoutMs);
            if (isBlank(vpcId) || isBlank(regionId)) {
                return Optional.empty();
            }
            String instanceId = fetchText("GET", ALIYUN_BASE + "/instance-id", Collections.<String, String>emptyMap(), timeoutMs);
            String zoneId = fetchText("GET", ALIYUN_BASE + "/zone-id", Collections.<String, String>emptyMap(), timeoutMs);
            String privateIp = fetchText("GET", ALIYUN_BASE + "/private-ipv4", Collections.<String, String>emptyMap(), timeoutMs);
            return Optional.of(new DetectedMetadata("aliyun", instanceId, regionId, zoneId, vpcId, privateIp));
        } catch (Exception ex) {
            log.debug("阿里云元数据探测不可用: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    Optional<DetectedMetadata> detectAws(int timeoutMs) {
        try {
            String token = fetchText("PUT", AWS_TOKEN_URL,
                    Collections.singletonMap("X-aws-ec2-metadata-token-ttl-seconds", "60"), timeoutMs);
            if (isBlank(token)) {
                return Optional.empty();
            }
            Map<String, String> headers = Collections.singletonMap("X-aws-ec2-metadata-token", token);
            String regionId = fetchText("GET", AWS_BASE + "/placement/region", headers, timeoutMs);
            String macsRaw = fetchText("GET", AWS_BASE + "/network/interfaces/macs/", headers, timeoutMs);
            if (isBlank(regionId) || isBlank(macsRaw)) {
                return Optional.empty();
            }
            String firstMac = macsRaw.split("\\r?\\n")[0].trim();
            if (firstMac.endsWith("/")) {
                firstMac = firstMac.substring(0, firstMac.length() - 1);
            }
            String vpcId = fetchText("GET", AWS_BASE + "/network/interfaces/macs/" + firstMac + "/vpc-id", headers, timeoutMs);
            if (isBlank(vpcId)) {
                return Optional.empty();
            }
            String instanceId = fetchText("GET", AWS_BASE + "/instance-id", headers, timeoutMs);
            String zoneId = fetchText("GET", AWS_BASE + "/placement/availability-zone", headers, timeoutMs);
            String privateIp = fetchText("GET", AWS_BASE + "/local-ipv4", headers, timeoutMs);
            return Optional.of(new DetectedMetadata("aws", instanceId, regionId, zoneId, vpcId, privateIp));
        } catch (Exception ex) {
            log.debug("AWS IMDSv2 元数据探测不可用: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    Optional<DetectedMetadata> detectGcp(int timeoutMs) {
        try {
            Map<String, String> headers = Collections.singletonMap("Metadata-Flavor", "Google");
            String zonePath = fetchText("GET", GCP_BASE + "/instance/zone", headers, timeoutMs);
            String networkPath = fetchText("GET", GCP_BASE + "/instance/network-interfaces/0/network", headers, timeoutMs);
            if (isBlank(zonePath) || isBlank(networkPath)) {
                return Optional.empty();
            }
            String zoneId = lastPathSegment(zonePath);
            String regionId = regionFromGcpZone(zoneId);
            String vpcId = lastPathSegment(networkPath);
            if (isBlank(regionId) || isBlank(vpcId)) {
                return Optional.empty();
            }
            String instanceId = fetchText("GET", GCP_BASE + "/instance/id", headers, timeoutMs);
            String privateIp = fetchText("GET", GCP_BASE + "/instance/network-interfaces/0/ip", headers, timeoutMs);
            return Optional.of(new DetectedMetadata("gcp", instanceId, regionId, zoneId, vpcId, privateIp));
        } catch (Exception ex) {
            log.debug("GCP 元数据探测不可用: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private static String lastPathSegment(String path) {
        if (isBlank(path)) {
            return null;
        }
        String s = path.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        int slash = s.lastIndexOf('/');
        return slash >= 0 ? s.substring(slash + 1) : s;
    }

    private static String regionFromGcpZone(String zoneId) {
        if (isBlank(zoneId)) {
            return null;
        }
        int lastDash = zoneId.lastIndexOf('-');
        return lastDash > 0 ? zoneId.substring(0, lastDash) : zoneId;
    }

    private String fetchText(String method, String url, Map<String, String> headers, int timeoutMs) {
        String body = httpClient.request(method, url, headers, timeoutMs);
        return body == null ? null : body.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public interface MetadataHttpClient {
        String request(String method, String url, Map<String, String> headers, int timeoutMs);
    }

    private static final class UrlConnectionMetadataHttpClient implements MetadataHttpClient {
        @Override
        public String request(String method, String urlStr, Map<String, String> headers, int timeoutMs) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod(method);
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setUseCaches(false);
                if (headers != null) {
                    for (Map.Entry<String, String> e : headers.entrySet()) {
                        conn.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
                int status = conn.getResponseCode();
                if (status < 200 || status >= 300) {
                    return null;
                }
                try (InputStream in = conn.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                    return new String(out.toByteArray(), StandardCharsets.UTF_8);
                }
            } catch (Exception ex) {
                return null;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DetectedMetadata {
        private String providerCode;
        private String instanceId;
        private String regionId;
        private String zoneId;
        private String vpcId;
        private String privateIp;
    }
}
