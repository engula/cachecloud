package com.sohu.cache.exception;

/**
 * 调用 cloud-provider-adaptor 或云主机业务校验失败时抛出的结构化异常
 */
public class CloudAdaptorException extends RuntimeException {

    private final int httpStatus;
    private final String code;
    private final Object data;

    public CloudAdaptorException(int httpStatus, String code, String message) {
        this(httpStatus, code, message, null, null);
    }

    public CloudAdaptorException(int httpStatus, String code, String message, Object data) {
        this(httpStatus, code, message, data, null);
    }

    public CloudAdaptorException(int httpStatus, String code, String message, Object data, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.code = code;
        this.data = data;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getCode() {
        return code;
    }

    public Object getData() {
        return data;
    }
}
