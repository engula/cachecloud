package com.sohu.cache.cloud.common;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sohu.cache.cloud.provider.ProviderException;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.validation.Valid;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GlobalExceptionHandler 单元测试
 */
public class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @Before
    public void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestIdFilter())
                .build();
    }

    @Test
    public void returns400WithAllValidationProblems() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"count\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void returns400OnMalformedJson() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void mapsCpaExceptionToMatchingStatusAndCode() throws Exception {
        mockMvc.perform(get("/test/vpc-mismatch"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("VPC_MISMATCH"))
                .andExpect(jsonPath("$.message").value("目标VPC不在主网"))
                .andExpect(jsonPath("$.data.targetVpcId").value("vpc-other"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void mapsUnknownExceptionTo500WithoutLeakingInternalMessage() throws Exception {
        mockMvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message", not(containsString("secret-db-detail"))))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void mapsProviderExceptionTo422WithStructuredPayload() throws Exception {
        mockMvc.perform(get("/test/provider-error"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("PROVIDER_ERROR"))
                .andExpect(jsonPath("$.data.providerCode").value("docker"))
                .andExpect(jsonPath("$.data.providerErrorCode").value("ImageNotFound"))
                .andExpect(jsonPath("$.data.providerRequestId").value("req-1"))
                .andExpect(jsonPath("$.data.throttling").value(false))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void mapsThrottlingProviderExceptionWithThrottlingTrue() throws Exception {
        mockMvc.perform(get("/test/provider-throttle"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("PROVIDER_ERROR"))
                .andExpect(jsonPath("$.data.providerErrorCode").value("Throttling"))
                .andExpect(jsonPath("$.data.throttling").value(true));
    }

    @Test
    public void mapsAsyncRequestTimeoutToStructuredJson503() throws Exception {
        mockMvc.perform(get("/test/async-timeout"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void returns405WhenRequestMethodNotSupported() throws Exception {
        mockMvc.perform(post("/test/only-get"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void returns415WhenContentTypeNotSupported() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_XML)
                        .content("<name>x</name>"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void returns406WhenAcceptHeaderNotAcceptable() throws Exception {
        mockMvc.perform(get("/test/ok").accept(MediaType.APPLICATION_XML))
                .andExpect(status().isNotAcceptable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void doesNotLogErrorLevelForSpringClientError() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            mockMvc.perform(post("/test/only-get"));

            for (ILoggingEvent event : appender.list) {
                assertThat(event.getLevel().levelInt)
                        .as("客户端错误不应记录为 ERROR: %s", event.getFormattedMessage())
                        .isLessThan(Level.ERROR.levelInt);
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    public void returns404EnvelopeWhenNoHandlerFound() throws Exception {
        mockMvc.perform(get("/test/no-handler"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    public void returnsOkEnvelopeWithRequestId() throws Exception {
        MDC.clear();
        mockMvc.perform(get("/test/ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data").value("pong"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @RestController
    static class TestController {

        @PostMapping("/test/validate")
        public ApiResponse<String> validate(@Valid @RequestBody SampleReq req) {
            return ApiResponse.ok(req.getName());
        }

        @GetMapping("/test/vpc-mismatch")
        public ApiResponse<Void> vpcMismatch() {
            throw new CpaException(ErrorCode.VPC_MISMATCH, "目标VPC不在主网",
                    Collections.singletonMap("targetVpcId", "vpc-other"));
        }

        @GetMapping("/test/boom")
        public ApiResponse<Void> boom() {
            throw new RuntimeException("secret-db-detail");
        }

        @GetMapping("/test/provider-error")
        public ApiResponse<Void> providerError() {
            throw new ProviderException("docker", "ImageNotFound", "镜像不存在", "req-1", false);
        }

        @GetMapping("/test/provider-throttle")
        public ApiResponse<Void> providerThrottle() {
            throw new ProviderException("aliyun", "Throttling", "请求限流", "req-2", true);
        }

        @GetMapping("/test/async-timeout")
        public ApiResponse<Void> asyncTimeout() {
            throw new AsyncRequestTimeoutException();
        }

        @GetMapping("/test/ok")
        public ApiResponse<String> ok() {
            return ApiResponse.ok("pong");
        }

        @GetMapping("/test/only-get")
        public ApiResponse<String> onlyGet() {
            return ApiResponse.ok("only-get");
        }

        @GetMapping("/test/no-handler")
        public ApiResponse<Void> noHandler() throws NoHandlerFoundException {
            throw new NoHandlerFoundException("GET", "/test/unknown", null);
        }
    }

    static class SampleReq {
        @NotBlank(message = "名称不能为空")
        private String name;
        @Min(value = 1, message = "数量至少为1")
        private int count;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }
}
