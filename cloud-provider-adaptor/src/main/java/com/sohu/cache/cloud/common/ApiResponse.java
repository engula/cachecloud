package com.sohu.cache.cloud.common;

import lombok.Data;
import org.slf4j.MDC;

/**
 * 统一 API 响应信封
 */
@Data
public class ApiResponse<T> {

    private boolean success;
    private String code;
    private String message;
    private T data;
    private String requestId;

    public static <T> ApiResponse<T> ok(T data) {
        ApiResponse<T> resp = new ApiResponse<T>();
        resp.setSuccess(true);
        resp.setCode(ErrorCode.OK.name());
        resp.setMessage(null);
        resp.setData(data);
        resp.setRequestId(MDC.get(RequestIdFilter.MDC_REQUEST_ID));
        return resp;
    }

    public static <T> ApiResponse<T> accepted(T data) {
        return ok(data);
    }

    public static <T> ApiResponse<T> error(ErrorCode errorCode, String message) {
        return error(errorCode, message, null);
    }

    public static <T> ApiResponse<T> error(ErrorCode errorCode, String message, T data) {
        ApiResponse<T> resp = new ApiResponse<T>();
        resp.setSuccess(false);
        resp.setCode(errorCode.name());
        resp.setMessage(message);
        resp.setData(data);
        resp.setRequestId(MDC.get(RequestIdFilter.MDC_REQUEST_ID));
        return resp;
    }
}
