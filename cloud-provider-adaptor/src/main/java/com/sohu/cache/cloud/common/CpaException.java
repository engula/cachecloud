package com.sohu.cache.cloud.common;

/**
 * 业务与校验异常，由 GlobalExceptionHandler 统一转换为标准响应信封
 */
public class CpaException extends RuntimeException {

    private final ErrorCode code;
    private final Object data;

    public CpaException(ErrorCode code, String message) {
        this(code, message, null, null);
    }

    public CpaException(ErrorCode code, String message, Object data) {
        this(code, message, data, null);
    }

    public CpaException(ErrorCode code, String message, Throwable cause) {
        this(code, message, null, cause);
    }

    public CpaException(ErrorCode code, String message, Object data, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.data = data;
    }

    public ErrorCode getCode() {
        return code;
    }

    public Object getData() {
        return data;
    }
}
