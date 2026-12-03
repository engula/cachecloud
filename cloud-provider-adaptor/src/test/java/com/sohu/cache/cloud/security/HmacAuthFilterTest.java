package com.sohu.cache.cloud.security;

import com.google.common.base.Ticker;
import com.sohu.cache.cloud.config.CpaProperties;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HmacAuthFilter 单元测试（覆盖全部 401 原因、403 CIDR、413 超大请求体、白名单与 cpa.client 属性）
 */
public class HmacAuthFilterTest {

    private static final String ACCESS_KEY = "cachecloud-web";
    private static final String SECRET = "unit-test-secret-key";
    private static final long FIXED_EPOCH = 1730419200L;
    private static final String NONCE = "11111111-1111-1111-1111-111111111111";

    private CpaProperties properties;
    private NonceCache nonceCache;
    private Clock fixedClock;
    private HmacAuthFilter filter;

    @Before
    public void setUp() {
        properties = new CpaProperties();
        properties.getSecurity().setClockSkewSeconds(300);
        ClientKey client = new ClientKey();
        client.setAccessKey(ACCESS_KEY);
        client.setSecretKey(SECRET);
        client.setName("unit-test-client");
        properties.getSecurity().setClients(Collections.singletonList(client));
        nonceCache = new NonceCache(300, Ticker.systemTicker());
        fixedClock = Clock.fixed(Instant.ofEpochSecond(FIXED_EPOCH), ZoneOffset.UTC);
        filter = new HmacAuthFilter(properties, nonceCache, fixedClock);
    }

    private MockHttpServletRequest signedRequest(String method, String uri, String query, byte[] body, long ts, String nonce) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        if (query != null) {
            req.setQueryString(query);
        }
        if (body != null) {
            req.setContent(body);
        }
        String bodyHash = HmacSigner.sha256Hex(body == null ? new byte[0] : body);
        String sts = HmacSigner.stringToSign(method, uri, String.valueOf(ts), nonce, bodyHash);
        String sig = HmacSigner.sign(SECRET, sts);
        req.addHeader(HmacAuthFilter.HEADER_ACCESS_KEY, ACCESS_KEY);
        req.addHeader(HmacAuthFilter.HEADER_TIMESTAMP, String.valueOf(ts));
        req.addHeader(HmacAuthFilter.HEADER_NONCE, nonce);
        req.addHeader(HmacAuthFilter.HEADER_SIGNATURE, sig);
        return req;
    }

    @Test
    public void acceptsValidSignedRequestAndSetsClientAttribute() throws Exception {
        byte[] body = "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        MockHttpServletRequest req = signedRequest("POST", "/v1/credentials", "verify=true", body, FIXED_EPOCH, NONCE);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(req, res, chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
        assertThat(chain.getRequest().getAttribute("cpa.client")).isEqualTo(ACCESS_KEY);
    }

    @Test
    public void acceptsTimestampAtExactWindowBoundary() throws Exception {
        MockHttpServletRequest pastBoundary = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH - 300, "n-boundary-past");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        MockFilterChain chain1 = new MockFilterChain();
        filter.doFilter(pastBoundary, res1, chain1);
        assertThat(res1.getStatus()).isEqualTo(200);
        assertThat(chain1.getRequest()).isNotNull();

        MockHttpServletRequest futureBoundary = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH + 300, "n-boundary-future");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        MockFilterChain chain2 = new MockFilterChain();
        filter.doFilter(futureBoundary, res2, chain2);
        assertThat(res2.getStatus()).isEqualTo(200);
        assertThat(chain2.getRequest()).isNotNull();
    }

    @Test
    public void rejectsFutureExpiredNonNumericAndOverflowTimestamps() throws Exception {
        MockHttpServletRequest futureExpired = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH + 301, "n-future-exp");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        filter.doFilter(futureExpired, res1, new MockFilterChain());
        assertThat(res1.getStatus()).isEqualTo(401);
        assertThat(res1.getContentAsString()).contains("timestamp expired");

        MockHttpServletRequest nonNumeric = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, "n-nan");
        nonNumeric.removeHeader(HmacAuthFilter.HEADER_TIMESTAMP);
        nonNumeric.addHeader(HmacAuthFilter.HEADER_TIMESTAMP, "not-a-number");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(nonNumeric, res2, new MockFilterChain());
        assertThat(res2.getStatus()).isEqualTo(401);
        assertThat(res2.getContentAsString()).contains("timestamp expired");

        // 防止 Math.abs(now - ts) 在 Long.MIN_VALUE 时符号溢出绕过时间窗口
        long overflowTs = FIXED_EPOCH - Long.MIN_VALUE;
        MockHttpServletRequest overflowReq = signedRequest("GET", "/v1/providers", null, new byte[0], overflowTs, "n-overflow");
        MockHttpServletResponse res3 = new MockHttpServletResponse();
        filter.doFilter(overflowReq, res3, new MockFilterChain());
        assertThat(res3.getStatus()).isEqualTo(401);
        assertThat(res3.getContentAsString()).contains("timestamp expired");
    }

    @Test
    public void doesNotBypassPathTraversalOrSemicolonDisguisedUrls() throws Exception {
        String[] maliciousPaths = {
                "/actuator/..;/v1/providers",
                "/webjars/../v1/credentials",
                "/swagger-resources/%2e%2e/v1/vms",
                "/actuator/%2E%2E;/v1/providers",
                "/webjars/foo\\..\\..\\v1/providers"
        };
        for (String path : maliciousPaths) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse res = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(req, res, chain);

            assertThat(res.getStatus()).as("malicious path %s must not bypass HMAC", path).isEqualTo(401);
            assertThat(chain.getRequest()).as("malicious path %s must not reach chain", path).isNull();
        }
    }

    @Test
    public void rejectsMissingHeadersWith401() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/providers");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("UNAUTHORIZED").contains("missing headers");
    }

    @Test
    public void rejectsUnknownAccessKeyWith401() throws Exception {
        MockHttpServletRequest req = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, NONCE);
        req.removeHeader(HmacAuthFilter.HEADER_ACCESS_KEY);
        req.addHeader(HmacAuthFilter.HEADER_ACCESS_KEY, "unknown-client");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("UNAUTHORIZED").contains("unknown access key");
    }

    @Test
    public void rejectsExpiredTimestampBeforeCachingNonce() throws Exception {
        MockHttpServletRequest expired = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH - 301, "n-stale");
        MockHttpServletResponse res1 = new MockHttpServletResponse();

        filter.doFilter(expired, res1, new MockFilterChain());

        assertThat(res1.getStatus()).isEqualTo(401);
        assertThat(res1.getContentAsString()).contains("UNAUTHORIZED").contains("timestamp expired");

        // 过期请求不应占用 nonce 缓存
        MockHttpServletRequest fresh = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, "n-stale");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(fresh, res2, chain);
        assertThat(res2.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    public void rejectsReusedNonceWith401() throws Exception {
        MockHttpServletRequest first = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, NONCE);
        filter.doFilter(first, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest second = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, NONCE);
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(second, res2, new MockFilterChain());

        assertThat(res2.getStatus()).isEqualTo(401);
        assertThat(res2.getContentAsString()).contains("UNAUTHORIZED").contains("nonce reused");
    }

    @Test
    public void rejectsReplayedRequestBeforeReachingBusinessChain() throws Exception {
        MockHttpServletRequest first = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, NONCE);
        filter.doFilter(first, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest replay = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, NONCE);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(replay, res, chain);

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("nonce reused");
        assertThat(chain.getRequest()).as("重放请求不得进入业务链路").isNull();
    }

    @Test
    public void rejectsBadSignatureWithoutConsumingNonce() throws Exception {
        MockHttpServletRequest bad = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, "n-bad-then-good");
        bad.removeHeader(HmacAuthFilter.HEADER_SIGNATURE);
        bad.addHeader(HmacAuthFilter.HEADER_SIGNATURE, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        MockHttpServletResponse resBad = new MockHttpServletResponse();
        filter.doFilter(bad, resBad, new MockFilterChain());

        assertThat(resBad.getStatus()).isEqualTo(401);
        assertThat(resBad.getContentAsString()).contains("UNAUTHORIZED").contains("bad signature");

        // 验签失败不得占用 nonce，同一 nonce 的正确签名请求应放行
        MockHttpServletRequest good = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, "n-bad-then-good");
        MockHttpServletResponse resGood = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(good, resGood, chain);

        assertThat(resGood.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    public void reportsBadSignatureWhenNonceAlreadyUsed() throws Exception {
        MockHttpServletRequest first = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, NONCE);
        filter.doFilter(first, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest tampered = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, NONCE);
        tampered.removeHeader(HmacAuthFilter.HEADER_SIGNATURE);
        tampered.addHeader(HmacAuthFilter.HEADER_SIGNATURE, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(tampered, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("bad signature");
        assertThat(res.getContentAsString()).doesNotContain("nonce reused");
    }

    @Test
    public void rejectsBadSignatureWith401() throws Exception {
        MockHttpServletRequest req = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, "n-bad-sig");
        req.removeHeader(HmacAuthFilter.HEADER_SIGNATURE);
        req.addHeader(HmacAuthFilter.HEADER_SIGNATURE, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("UNAUTHORIZED").contains("bad signature");
    }

    @Test
    public void bypassesActuatorSwaggerAndErrorPaths() throws Exception {
        String[] bypassPaths = {
                "/actuator/health",
                "/v2/api-docs",
                "/swagger-ui.html",
                "/swagger-resources/configuration/ui",
                "/webjars/springfox-swagger-ui/swagger-ui.css",
                "/error"
        };
        for (String path : bypassPaths) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse res = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(req, res, chain);

            assertThat(chain.getRequest()).as("path %s should bypass HMAC", path).isNotNull();
            assertThat(res.getStatus()).isEqualTo(200);
        }
    }

    @Test
    public void enforcesAllowedCidrsWhenConfigured() throws Exception {
        properties.getSecurity().setAllowedCidrs(Collections.singletonList("127.0.0.1/32"));
        filter = new HmacAuthFilter(properties, nonceCache, fixedClock);

        MockHttpServletRequest denied = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, "n-cidr-deny");
        denied.setRemoteAddr("10.0.0.99");
        MockHttpServletResponse resDenied = new MockHttpServletResponse();
        filter.doFilter(denied, resDenied, new MockFilterChain());
        assertThat(resDenied.getStatus()).isEqualTo(403);
        assertThat(resDenied.getContentAsString()).contains("FORBIDDEN");

        MockHttpServletRequest allowed = signedRequest("GET", "/v1/providers", null, new byte[0], FIXED_EPOCH, "n-cidr-allow");
        allowed.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse resAllowed = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(allowed, resAllowed, chain);
        assertThat(resAllowed.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    public void rejectsOversizedBodyWith413() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v1/vms");
        req.setContent(new byte[CachedBodyRequestWrapper.MAX_BODY_BYTES + 1]);
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(413);
    }
}
