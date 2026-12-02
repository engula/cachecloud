package com.sohu.cache.cloud.common;

import org.junit.After;
import org.junit.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RequestIdFilter 单元测试
 */
public class RequestIdFilterTest {

    @After
    public void tearDown() {
        MDC.clear();
    }

    @Test
    public void generatesRequestIdSetsHeaderAndMdcAndClearsAfterChain() throws Exception {
        RequestIdFilter filter = new RequestIdFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/providers");
        req.setAttribute("cpa.client", "cachecloud-web");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<String> seenRequestId = new AtomicReference<String>();
        AtomicReference<String> seenClient = new AtomicReference<String>();
        FilterChain chain = (request, response) -> {
            seenRequestId.set(MDC.get(RequestIdFilter.MDC_REQUEST_ID));
            seenClient.set(MDC.get(RequestIdFilter.MDC_CPA_CLIENT));
        };

        filter.doFilter(req, res, chain);

        assertThat(seenRequestId.get()).isNotBlank();
        assertThat(res.getHeader(RequestIdFilter.HEADER_REQUEST_ID)).isEqualTo(seenRequestId.get());
        assertThat(seenClient.get()).isEqualTo("cachecloud-web");
        assertThat(MDC.get(RequestIdFilter.MDC_REQUEST_ID)).isNull();
        assertThat(MDC.get(RequestIdFilter.MDC_CPA_CLIENT)).isNull();
    }

    @Test
    public void preservesIncomingRequestIdHeader() throws Exception {
        RequestIdFilter filter = new RequestIdFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/providers");
        req.addHeader(RequestIdFilter.HEADER_REQUEST_ID, "req-fixed-123");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<String> seenRequestId = new AtomicReference<String>();
        filter.doFilter(req, res, (request, response) -> seenRequestId.set(MDC.get(RequestIdFilter.MDC_REQUEST_ID)));

        assertThat(seenRequestId.get()).isEqualTo("req-fixed-123");
        assertThat(res.getHeader(RequestIdFilter.HEADER_REQUEST_ID)).isEqualTo("req-fixed-123");
    }
}
