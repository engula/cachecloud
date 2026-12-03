package com.sohu.cache.cloud.common;

import org.slf4j.MDC;
import org.springframework.boot.web.servlet.error.ErrorAttributes;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

import javax.servlet.RequestDispatcher;
import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 容器级错误（未知路径 404、Servlet 级异常 500 等）的统一响应信封。
 * 取代 Spring Boot BasicErrorController 的默认结构，保证所有错误响应都是
 * {success, code, message, data, requestId}，调用方无需为 404 单独降级处理。
 */
@Component
public class ApiErrorAttributes implements ErrorAttributes {

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest webRequest, boolean includeStackTrace) {
        int status = resolveStatus(webRequest);
        ErrorCode code = resolveCode(status);

        Map<String, Object> attributes = new LinkedHashMap<String, Object>();
        attributes.put("success", Boolean.FALSE);
        attributes.put("code", code.name());
        attributes.put("message", resolveMessage(status, webRequest));
        attributes.put("data", null);
        attributes.put("requestId", resolveRequestId(webRequest));
        return attributes;
    }

    @Override
    public Throwable getError(WebRequest webRequest) {
        Object error = webRequest.getAttribute(RequestDispatcher.ERROR_EXCEPTION, RequestAttributes.SCOPE_REQUEST);
        return error instanceof Throwable ? (Throwable) error : null;
    }

    private int resolveStatus(WebRequest webRequest) {
        Object status = webRequest.getAttribute(RequestDispatcher.ERROR_STATUS_CODE, RequestAttributes.SCOPE_REQUEST);
        if (status instanceof Number) {
            return ((Number) status).intValue();
        }
        return ErrorCode.INTERNAL_ERROR.getHttpStatus();
    }

    private ErrorCode resolveCode(int status) {
        if (status == ErrorCode.NOT_FOUND.getHttpStatus()) {
            return ErrorCode.NOT_FOUND;
        }
        if (status == ErrorCode.METHOD_NOT_ALLOWED.getHttpStatus()) {
            return ErrorCode.METHOD_NOT_ALLOWED;
        }
        if (status == ErrorCode.NOT_ACCEPTABLE.getHttpStatus()) {
            return ErrorCode.NOT_ACCEPTABLE;
        }
        if (status == ErrorCode.UNSUPPORTED_MEDIA_TYPE.getHttpStatus()) {
            return ErrorCode.UNSUPPORTED_MEDIA_TYPE;
        }
        if (status == ErrorCode.UNAUTHORIZED.getHttpStatus()) {
            return ErrorCode.UNAUTHORIZED;
        }
        if (status == ErrorCode.FORBIDDEN.getHttpStatus()) {
            return ErrorCode.FORBIDDEN;
        }
        if (status == ErrorCode.CONFLICT.getHttpStatus()) {
            return ErrorCode.CONFLICT;
        }
        if (status >= 400 && status < 500) {
            return ErrorCode.INVALID_PARAM;
        }
        return ErrorCode.INTERNAL_ERROR;
    }

    private String resolveMessage(int status, WebRequest webRequest) {
        if (status == ErrorCode.NOT_FOUND.getHttpStatus()) {
            return "接口不存在: " + resolvePath(webRequest);
        }
        if (status == ErrorCode.METHOD_NOT_ALLOWED.getHttpStatus()) {
            return "请求方法不被支持";
        }
        if (status == ErrorCode.NOT_ACCEPTABLE.getHttpStatus()) {
            return "没有可接受的响应媒体类型";
        }
        if (status == ErrorCode.UNSUPPORTED_MEDIA_TYPE.getHttpStatus()) {
            return "不支持的请求媒体类型";
        }
        if (status == ErrorCode.UNAUTHORIZED.getHttpStatus()) {
            return "未认证";
        }
        if (status == ErrorCode.FORBIDDEN.getHttpStatus()) {
            return "禁止访问";
        }
        if (status >= 500) {
            return "服务内部错误";
        }
        return "请求参数无效";
    }

    private String resolvePath(WebRequest webRequest) {
        Object path = webRequest.getAttribute(RequestDispatcher.ERROR_REQUEST_URI, RequestAttributes.SCOPE_REQUEST);
        return path == null ? "" : String.valueOf(path);
    }

    private String resolveRequestId(WebRequest webRequest) {
        Object attribute = webRequest.getAttribute(RequestIdFilter.ATTR_REQUEST_ID, RequestAttributes.SCOPE_REQUEST);
        if (attribute != null) {
            return String.valueOf(attribute);
        }
        String requestId = MDC.get(RequestIdFilter.MDC_REQUEST_ID);
        if (requestId != null && !requestId.trim().isEmpty()) {
            return requestId;
        }
        if (webRequest instanceof NativeWebRequest) {
            HttpServletRequest request = ((NativeWebRequest) webRequest).getNativeRequest(HttpServletRequest.class);
            if (request != null) {
                String header = request.getHeader(RequestIdFilter.HEADER_REQUEST_ID);
                if (header != null && !header.trim().isEmpty()) {
                    return header;
                }
            }
        }
        return null;
    }
}
