package com.sohu.cache.cloud.common;

import org.junit.Before;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.error.ErrorAttributes;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ApiErrorAttributes 单元测试：容器级错误（未知路径 404 等）同样返回统一响应信封
 */
public class ApiErrorAttributesTest {

    private ApiErrorAttributes errorAttributes;

    @Before
    public void setUp() {
        errorAttributes = new ApiErrorAttributes();
    }

    @Test
    public void returnsNotFoundEnvelopeForUnknownPath() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/unknown");
        request.setAttribute("javax.servlet.error.status_code", 404);
        request.setAttribute("javax.servlet.error.request_uri", "/v1/unknown");
        request.setAttribute(RequestIdFilter.ATTR_REQUEST_ID, "req-404");

        Map<String, Object> attributes = errorAttributes.getErrorAttributes(
                new ServletWebRequest(request), false);

        assertThat(attributes.get("success")).isEqualTo(false);
        assertThat(attributes.get("code")).isEqualTo("NOT_FOUND");
        assertThat(attributes.get("requestId")).isEqualTo("req-404");
        assertThat(String.valueOf(attributes.get("message"))).contains("/v1/unknown");
    }

    @Test
    public void returnsInternalErrorEnvelopeForServerError() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/boom");
        request.setAttribute("javax.servlet.error.status_code", 500);
        request.setAttribute("javax.servlet.error.exception",
                new IllegalStateException("secret-db-detail"));
        request.setAttribute(RequestIdFilter.ATTR_REQUEST_ID, "req-500");

        Map<String, Object> attributes = errorAttributes.getErrorAttributes(
                new ServletWebRequest(request), false);

        assertThat(attributes.get("success")).isEqualTo(false);
        assertThat(attributes.get("code")).isEqualTo("INTERNAL_ERROR");
        assertThat(String.valueOf(attributes.get("message"))).doesNotContain("secret-db-detail");
    }

    @Test
    public void fallsBackToRequestIdHeaderWhenAttributeMissing() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/unknown");
        request.setAttribute("javax.servlet.error.status_code", 404);
        request.addHeader(RequestIdFilter.HEADER_REQUEST_ID, "req-header");

        Map<String, Object> attributes = errorAttributes.getErrorAttributes(
                new ServletWebRequest(request), false);

        assertThat(attributes.get("requestId")).isEqualTo("req-header");
    }

    @Test
    public void replacesSpringBootDefaultErrorAttributesBean() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ErrorMvcAutoConfiguration.class))
                .withUserConfiguration(ApiErrorAttributes.class, DispatcherServletPathConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(ErrorAttributes.class);
                    assertThat(context.getBean(ErrorAttributes.class)).isInstanceOf(ApiErrorAttributes.class);
                });
    }

    @org.springframework.context.annotation.Configuration
    static class DispatcherServletPathConfig {

        @org.springframework.context.annotation.Bean
        org.springframework.boot.autoconfigure.web.servlet.DispatcherServletPath dispatcherServletPath() {
            return () -> "/";
        }
    }
}
