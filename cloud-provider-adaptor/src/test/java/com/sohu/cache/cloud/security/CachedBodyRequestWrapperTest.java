package com.sohu.cache.cloud.security;

import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.StreamUtils;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * CachedBodyRequestWrapper 单元测试
 */
public class CachedBodyRequestWrapperTest {

    @Test
    public void allowsReadingBodyMultipleTimesViaStreamAndReader() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v1/credentials");
        req.setCharacterEncoding("UTF-8");
        req.setContent("{\"name\":\"测试\"}".getBytes(StandardCharsets.UTF_8));

        CachedBodyRequestWrapper wrapper = new CachedBodyRequestWrapper(req);

        byte[] first = StreamUtils.copyToByteArray(wrapper.getInputStream());
        byte[] second = StreamUtils.copyToByteArray(wrapper.getInputStream());
        BufferedReader reader = wrapper.getReader();
        String viaReader = reader.readLine();

        assertThat(new String(first, StandardCharsets.UTF_8)).isEqualTo("{\"name\":\"测试\"}");
        assertThat(new String(second, StandardCharsets.UTF_8)).isEqualTo("{\"name\":\"测试\"}");
        assertThat(viaReader).isEqualTo("{\"name\":\"测试\"}");
        assertThat(new String(wrapper.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"name\":\"测试\"}");
    }

    @Test
    public void rejectsPayloadLargerThanOneMiB() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/v1/vms");
        req.setContent(new byte[CachedBodyRequestWrapper.MAX_BODY_BYTES + 1]);

        assertThatThrownBy(() -> new CachedBodyRequestWrapper(req))
                .isInstanceOf(CachedBodyRequestWrapper.PayloadTooLargeException.class);
    }
}
