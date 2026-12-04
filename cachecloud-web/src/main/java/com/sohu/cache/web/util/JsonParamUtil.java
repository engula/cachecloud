package com.sohu.cache.web.util;

import java.util.HashMap;
import java.util.Map;

import org.springframework.web.util.HtmlUtils;

import com.alibaba.fastjson.JSONObject;

/**
 * 解析以 JSON 形式传入的请求参数。
 *
 * <p>背景：{@code XssFilter}（注册在 {@code /*} 上）会对**所有**请求参数做 HTML 转义，
 * 双引号被转成 {@code &quot;}。以 JSON 形式传入的参数（如应用工具的「数据分析清理」
 * 的 params、任务参数编辑的 prettyParamText）因此在服务端拿到的是
 * {@code {&quot;operateType&quot;:...}} 这种形态，直接交给 fastjson 解析必然抛
 * {@code JSONException: illegal identifier}，接口返回 500。
 *
 * <p>这里先做一次反转义再解析。对**未被转义**的输入是幂等的（{@code htmlUnescape}
 * 只认 HTML 实体，普通 JSON 原样返回），所以对未经过 XssFilter 的调用方同样安全。
 */
public final class JsonParamUtil {

    private JsonParamUtil() {
    }

    /**
     * 解析 JSON 字符串参数为 Map（fastjson 的宽松模式，值类型按内容推断）。
     *
     * @param rawParams 原始参数值，可能已经被 XssFilter 转义
     * @return 解析结果；入参为空时返回空 Map
     */
    public static Map<String, Object> parseMap(String rawParams) {
        String json = unescape(rawParams);
        if (json == null || json.trim().isEmpty()) {
            return new HashMap<String, Object>();
        }
        return JSONObject.parseObject(json, Map.class);
    }

    /**
     * 解析 JSON 字符串参数为 JSONObject。
     *
     * @param rawParams 原始参数值，可能已经被 XssFilter 转义
     * @return 解析结果；入参为空时返回 null
     */
    public static JSONObject parseObject(String rawParams) {
        String json = unescape(rawParams);
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        return JSONObject.parseObject(json);
    }

    /**
     * 反转义 XssFilter 的 HTML 转义；不是合法实体时原样返回。
     */
    private static String unescape(String rawParams) {
        if (rawParams == null) {
            return null;
        }
        return HtmlUtils.htmlUnescape(rawParams);
    }
}
