package com.sohu.cache.cloud.provider.gcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * GcpComputeClient 单元测试（本地 JDK HttpServer）：
 * 验证 Bearer 鉴权、分页 nextPageToken、aggregated 聚合、X-HTTP-Method-Override: PATCH、404 getOrNull 与 429 限流映射
 */
public class GcpComputeClientTest {

    private HttpServer server;
    private GcpComputeClient client;
    private final AtomicReference<String> lastOverrideHeader = new AtomicReference<String>();
    private final AtomicReference<String> lastAuthHeader = new AtomicReference<String>();

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        // 分页测试
        server.createContext("/projects/p1/regions", exchange -> {
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String query = exchange.getRequestURI().getQuery();
            String body = (query != null && query.contains("pageToken=p2"))
                    ? "{\"items\":[{\"name\":\"us-west1\"}]}"
                    : "{\"items\":[{\"name\":\"us-central1\"}],\"nextPageToken\":\"p2\"}";
            respond(exchange, 200, body);
        });

        // aggregated 测试
        server.createContext("/projects/p1/aggregated/instances", exchange -> {
            String body = "{\"items\":{\"zones/us-central1-a\":{\"instances\":[{\"name\":\"vm-1\"}]},"
                    + "\"zones/us-central1-b\":{\"warning\":{\"code\":\"NO_RESULTS_ON_PAGE\"}}}}";
            respond(exchange, 200, body);
        });

        // PATCH 覆盖头测试
        server.createContext("/projects/p1/global/firewalls/fw-1", exchange -> {
            lastOverrideHeader.set(exchange.getRequestHeaders().getFirst("X-HTTP-Method-Override"));
            respond(exchange, 200, "{\"status\":\"DONE\"}");
        });

        // 404 测试
        server.createContext("/projects/p1/zones/us-central1-a/instances/missing", exchange ->
                respond(exchange, 404, "{\"error\":{\"code\":404,\"message\":\"Not found\",\"errors\":[{\"reason\":\"notFound\"}]}}"));

        // 429 限流测试
        server.createContext("/projects/p1/throttled", exchange ->
                respond(exchange, 429, "{\"error\":{\"code\":429,\"message\":\"Rate limit exceeded\",\"errors\":[{\"reason\":\"rateLimitExceeded\"}]}}"));

        // 规范状态码 + reason + 请求 ID（trace context）测试
        server.createContext("/projects/p1/forbidden", exchange -> {
            exchange.getResponseHeaders().add("X-Cloud-Trace-Context", "trace-abc");
            exchange.getResponseHeaders().add("X-GUploader-UploadID", "gcs-upload-id");
            respond(exchange, 403, "{\"error\":{\"code\":403,\"message\":\"Permission denied\","
                    + "\"status\":\"PERMISSION_DENIED\",\"errors\":[{\"reason\":\"forbidden\",\"domain\":\"global\"}]}}");
        });

        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        GoogleCredentials creds = GoogleCredentials.create(
                new AccessToken("unit-test-bearer-token", new Date(System.currentTimeMillis() + 3600_000L)));
        client = new GcpComputeClient(baseUrl, "p1", "sa@p1.iam.gserviceaccount.com", creds, 5000);
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    public void handlesPaginationAggregationPatchOverride404AndThrottling() {
        List<JsonNode> regions = client.getPaginatedItems("/projects/p1/regions", 10);
        assertThat(regions).extracting(n -> n.path("name").asText()).containsExactly("us-central1", "us-west1");
        assertThat(lastAuthHeader.get()).isEqualTo("Bearer unit-test-bearer-token");

        Map<String, List<JsonNode>> agg = client.getAggregatedItems("/projects/p1/aggregated/instances", "instances", 10);
        assertThat(agg).containsOnlyKeys("zones/us-central1-a");
        assertThat(agg.get("zones/us-central1-a")).hasSize(1);

        JsonNode patchResp = client.patch("/projects/p1/global/firewalls/fw-1", Collections.singletonMap("sourceRanges", Collections.singletonList("10.0.0.0/8")));
        assertThat(patchResp.path("status").asText()).isEqualTo("DONE");
        assertThat(lastOverrideHeader.get()).isEqualTo("PATCH");

        assertThat(client.getOrNull("/projects/p1/zones/us-central1-a/instances/missing")).isNull();

        assertThatThrownBy(() -> client.get("/projects/p1/throttled"))
                .isInstanceOf(ProviderException.class)
                .matches(e -> {
                    ProviderException pe = (ProviderException) e;
                    return "gcp".equals(pe.getProviderCode())
                            && "rateLimitExceeded".equals(pe.getProviderErrorCode())
                            && pe.isThrottling();
                });
    }

    @Test
    public void keepsCanonicalStatusAndCarriesReasonAndTraceContextRequestId() {
        assertThatThrownBy(() -> client.get("/projects/p1/forbidden"))
                .isInstanceOf(ProviderException.class)
                .matches(e -> {
                    ProviderException pe = (ProviderException) e;
                    // 规范状态码为主，reason 只作为补充信息；请求 ID 取自 trace context
                    return "PERMISSION_DENIED".equals(pe.getProviderErrorCode())
                            && pe.getProviderMessage().contains("forbidden")
                            && pe.getProviderMessage().contains("403")
                            && "trace-abc".equals(pe.getProviderRequestId());
                });
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int code, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
