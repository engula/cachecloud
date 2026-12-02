package com.sohu.cache.configuration;

import com.sohu.cache.web.util.HmacSigner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.time.Clock;
import java.util.Collections;
import java.util.UUID;

/**
 * cloud-provider-adaptor 客户端 RestTemplate 装配（HMAC-SHA256 签名拦截器 + 非抛错响应处理器）
 */
@Configuration
@EnableConfigurationProperties(CloudAdaptorProperties.class)
public class CloudAdaptorConfig {

    public static final String HEADER_ACCESS_KEY = "X-CPA-Access-Key";
    public static final String HEADER_TIMESTAMP = "X-CPA-Timestamp";
    public static final String HEADER_NONCE = "X-CPA-Nonce";
    public static final String HEADER_SIGNATURE = "X-CPA-Signature";

    @Bean(name = "cloudAdaptorRestTemplate")
    public RestTemplate cloudAdaptorRestTemplate(CloudAdaptorProperties properties) {
        HttpComponentsClientHttpRequestFactory factory = new HttpComponentsClientHttpRequestFactory();
        factory.setConnectTimeout(Math.max(500, properties.getConnectTimeoutMs()));
        factory.setReadTimeout(Math.max(1000, properties.getReadTimeoutMs()));

        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.setInterceptors(Collections.<ClientHttpRequestInterceptor>singletonList(
                new HmacRequestInterceptor(properties, Clock.systemUTC())));
        restTemplate.setErrorHandler(new NoThrowResponseErrorHandler());
        return restTemplate;
    }

    /**
     * 对发往 cloud-provider-adaptor 的每个请求附加 HMAC-SHA256 签名头（仅签 rawPath，不含查询串）
     */
    static final class HmacRequestInterceptor implements ClientHttpRequestInterceptor {

        private final CloudAdaptorProperties properties;
        private final Clock clock;

        HmacRequestInterceptor(CloudAdaptorProperties properties, Clock clock) {
            this.properties = properties;
            this.clock = clock;
        }

        @Override
        public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
                throws IOException {
            String secret = properties.getSecretKey();
            if (secret == null || secret.trim().isEmpty()) {
                throw new IllegalStateException("未配置 cachecloud.cloud.adaptor.secret-key，无法签名请求适配器");
            }
            String method = request.getMethodValue();
            String rawPath = request.getURI().getRawPath();
            String timestamp = String.valueOf(clock.instant().getEpochSecond());
            String nonce = UUID.randomUUID().toString();
            String bodyHash = HmacSigner.sha256Hex(body);
            String stringToSign = HmacSigner.stringToSign(method, rawPath, timestamp, nonce, bodyHash);
            String signature = HmacSigner.sign(secret, stringToSign);

            HttpHeaders headers = request.getHeaders();
            headers.set(HEADER_ACCESS_KEY, properties.getAccessKey());
            headers.set(HEADER_TIMESTAMP, timestamp);
            headers.set(HEADER_NONCE, nonce);
            headers.set(HEADER_SIGNATURE, signature);
            return execution.execute(request, body);
        }
    }

    /**
     * 禁止 RestTemplate 自动抛出 HttpStatusCodeException，让客户端完整反序列化 4xx/5xx 统一错误信封
     */
    static final class NoThrowResponseErrorHandler implements ResponseErrorHandler {
        @Override
        public boolean hasError(ClientHttpResponse response) throws IOException {
            return false;
        }

        @Override
        public void handleError(ClientHttpResponse response) throws IOException {
            // 不抛出异常，由 CloudProviderAdaptorClient 统一解析错误信封
        }
    }
}
