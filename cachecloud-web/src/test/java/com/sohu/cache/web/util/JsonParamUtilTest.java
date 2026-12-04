package com.sohu.cache.web.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Map;

import org.junit.Test;
import org.springframework.web.util.HtmlUtils;

/**
 * 回归测试：XssFilter 会对所有请求参数做 HTML 转义，" 变成 &quot;，
 * 以 JSON 形式传入的参数直接解析必然失败。这里锁定「先反转义再解析」的行为。
 */
public class JsonParamUtilTest {

    @Test
    public void parsesJsonParamThatWasHtmlEscapedByXssFilter() {
        // XssHttpServletRequestWrapper.getParameter() 的真实效果
        String escaped = HtmlUtils.htmlEscape("{\"operateType\":\"0\",\"pattern\":\"e2e:scan:*\"}");

        Map<String, Object> map = JsonParamUtil.parseMap(escaped);

        assertEquals("0", map.get("operateType"));
        assertEquals("e2e:scan:*", map.get("pattern"));
    }

    @Test
    public void parsesPlainJsonParamWithoutEscaping() {
        Map<String, Object> map = JsonParamUtil.parseMap("{\"operateType\":\"1\",\"perCount\":100}");

        assertEquals("1", map.get("operateType"));
        assertEquals(100, map.get("perCount"));
    }

    @Test
    public void parsesJsonObjectParamThatWasHtmlEscaped() {
        String escaped = HtmlUtils.htmlEscape("{\"appId\":1,\"nodes\":\"127.0.0.1:6379\"}");

        String json = JsonParamUtil.parseObject(escaped).toJSONString();

        assertTrue(json.contains("\"appId\":1"));
        assertTrue(json.contains("\"nodes\":\"127.0.0.1:6379\""));
    }

    @Test
    public void blankParamYieldsEmptyMap() {
        assertTrue(JsonParamUtil.parseMap(null).isEmpty());
        assertTrue(JsonParamUtil.parseMap("  ").isEmpty());
    }
}
