package com.sohu.cache.cloud.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.config.CpaProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * HMAC-SHA256 认证过滤器。
 * 校验顺序：白名单豁免 -> CIDR 校验 -> 请求体大小 -> 必填头 -> 已知 AccessKey -> 时间窗口 -> 常量时间验签 -> Nonce 防重放。
 */
public class HmacAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HmacAuthFilter.class);

    public static final String HEADER_ACCESS_KEY = "X-CPA-Access-Key";
    public static final String HEADER_TIMESTAMP = "X-CPA-Timestamp";
    public static final String HEADER_NONCE = "X-CPA-Nonce";
    public static final String HEADER_SIGNATURE = "X-CPA-Signature";

    private final CpaProperties.Security securityConfig;
    private final Map<String, ClientKey> clientsByKey;
    private final NonceCache nonceCache;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public HmacAuthFilter(CpaProperties properties, NonceCache nonceCache) {
        this(properties, nonceCache, Clock.systemUTC());
    }

    public HmacAuthFilter(CpaProperties properties, NonceCache nonceCache, Clock clock) {
        this.securityConfig = properties.getSecurity();
        this.nonceCache = nonceCache;
        this.clock = clock;
        this.objectMapper = new ObjectMapper();
        this.clientsByKey = new HashMap<String, ClientKey>();
        if (securityConfig.getClients() != null) {
            for (ClientKey client : securityConfig.getClients()) {
                if (client != null && client.getAccessKey() != null) {
                    this.clientsByKey.put(client.getAccessKey(), client);
                }
            }
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (isBypassPath(request, path)) {
            filterChain.doFilter(request, response);
            return;
        }

        if (!isClientIpAllowed(request.getRemoteAddr())) {
            log.warn("拒绝未授权来源 IP 访问: path={}, remoteAddr={}", path, request.getRemoteAddr());
            writeError(request, response, HttpServletResponse.SC_FORBIDDEN, ErrorCode.FORBIDDEN, "客户端IP未在允许列表中");
            return;
        }

        if (request.getContentLengthLong() > CachedBodyRequestWrapper.MAX_BODY_BYTES) {
            writeError(request, response, 413, ErrorCode.INVALID_PARAM, "请求体超过1MiB限制");
            return;
        }

        String accessKey = request.getHeader(HEADER_ACCESS_KEY);
        String tsHeader = request.getHeader(HEADER_TIMESTAMP);
        String nonce = request.getHeader(HEADER_NONCE);
        String signature = request.getHeader(HEADER_SIGNATURE);

        if (isBlank(accessKey) || isBlank(tsHeader) || isBlank(nonce) || isBlank(signature)) {
            writeUnauthorized(request, response, "missing headers");
            return;
        }

        ClientKey client = clientsByKey.get(accessKey);
        if (client == null) {
            writeUnauthorized(request, response, "unknown access key");
            return;
        }

        long timestamp;
        try {
            timestamp = Long.parseLong(tsHeader.trim());
        } catch (NumberFormatException ex) {
            writeUnauthorized(request, response, "timestamp expired");
            return;
        }

        long nowSeconds = clock.instant().getEpochSecond();
        long skew = securityConfig.getClockSkewSeconds();
        if (timestamp < nowSeconds - skew || timestamp > nowSeconds + skew) {
            writeUnauthorized(request, response, "timestamp expired");
            return;
        }

        CachedBodyRequestWrapper wrapper;
        try {
            wrapper = new CachedBodyRequestWrapper(request);
        } catch (CachedBodyRequestWrapper.PayloadTooLargeException ex) {
            writeError(request, response, 413, ErrorCode.INVALID_PARAM, "请求体超过1MiB限制");
            return;
        }

        String bodyHash = HmacSigner.sha256Hex(wrapper.getBody());
        String stringToSign = HmacSigner.stringToSign(request.getMethod(), path, tsHeader.trim(), nonce, bodyHash);
        if (!HmacSigner.verify(client.getSecretKey(), signature, stringToSign)) {
            writeUnauthorized(request, response, "bad signature");
            return;
        }

        // 验签通过后才登记 nonce：只知道 access key 的调用方无法灌入伪造 nonce 挤掉已缓存条目
        if (!nonceCache.putIfAbsent(accessKey, nonce)) {
            writeUnauthorized(request, response, "nonce reused");
            return;
        }

        wrapper.setAttribute(RequestIdFilter.ATTR_CPA_CLIENT, client.getAccessKey());
        filterChain.doFilter(wrapper, response);
    }

    private boolean isBypassPath(HttpServletRequest request, String path) {
        if (!isSafeBypassTarget(path)) {
            return false;
        }
        String servletPath = request.getServletPath();
        if (servletPath != null && !servletPath.isEmpty() && !isSafeBypassTarget(servletPath)) {
            return false;
        }
        return true;
    }

    private boolean isSafeBypassTarget(String path) {
        if (path == null || hasTraversalOrPathParam(path)) {
            return false;
        }
        return "/actuator".equals(path)
                || path.startsWith("/actuator/")
                || "/v2/api-docs".equals(path)
                || "/swagger-ui.html".equals(path)
                || "/swagger-resources".equals(path)
                || path.startsWith("/swagger-resources/")
                || path.startsWith("/webjars/")
                || "/csrf".equals(path)
                || "/error".equals(path);
    }

    private boolean hasTraversalOrPathParam(String path) {
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("..")
                || lower.contains(";")
                || lower.contains("\\")
                || lower.contains("%2e")
                || lower.contains("%2f")
                || lower.contains("%3b")
                || lower.contains("%5c");
    }

    private boolean isClientIpAllowed(String remoteAddr) {
        List<String> cidrs = securityConfig.getAllowedCidrs();
        if (cidrs == null || cidrs.isEmpty()) {
            return true;
        }
        if (isBlank(remoteAddr)) {
            return false;
        }
        for (String cidr : cidrs) {
            if (matchesCidr(remoteAddr, cidr)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesCidr(String ip, String cidr) {
        if (isBlank(cidr)) {
            return false;
        }
        try {
            String[] parts = cidr.trim().split("/");
            if (parts.length > 2) {
                return false;
            }
            InetAddress target = InetAddress.getByName(ip);
            InetAddress network = InetAddress.getByName(parts[0]);
            byte[] targetBytes = target.getAddress();
            byte[] netBytes = network.getAddress();
            if (targetBytes.length != netBytes.length) {
                return false;
            }
            int maxBits = targetBytes.length * 8;
            int prefixLen = parts.length == 2 ? Integer.parseInt(parts[1]) : maxBits;
            if (prefixLen < 0 || prefixLen > maxBits) {
                return false;
            }
            int fullBytes = prefixLen / 8;
            int remainingBits = prefixLen % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (targetBytes[i] != netBytes[i]) {
                    return false;
                }
            }
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                if ((targetBytes[fullBytes] & mask) != (netBytes[fullBytes] & mask)) {
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException | NumberFormatException ex) {
            return false;
        }
    }

    private void writeUnauthorized(HttpServletRequest request, HttpServletResponse response, String reason) throws IOException {
        writeError(request, response, HttpServletResponse.SC_UNAUTHORIZED, ErrorCode.UNAUTHORIZED, reason);
    }

    private void writeError(HttpServletRequest request,
                            HttpServletResponse response,
                            int httpStatus,
                            ErrorCode code,
                            String message) throws IOException {
        String requestId = request.getHeader(RequestIdFilter.HEADER_REQUEST_ID);
        if (isBlank(requestId)) {
            requestId = UUID.randomUUID().toString();
        }
        response.setStatus(httpStatus);
        response.setHeader(RequestIdFilter.HEADER_REQUEST_ID, requestId);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ApiResponse<Void> body = ApiResponse.error(code, message);
        body.setRequestId(requestId);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
