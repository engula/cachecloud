package com.sohu.cache.cloud.common;

/**
 * 统一机器可读错误码及对应 HTTP 状态码
 */
public enum ErrorCode {
    OK(200),
    INVALID_PARAM(400),
    UNAUTHORIZED(401),
    FORBIDDEN(403),
    NOT_FOUND(404),
    METHOD_NOT_ALLOWED(405),
    NOT_ACCEPTABLE(406),
    CONFLICT(409),
    CREDENTIAL_EXPIRED(409),
    CREDENTIAL_EXPIRING(409),
    VPC_MISMATCH(409),
    UNSUPPORTED_MEDIA_TYPE(415),
    PROVIDER_ERROR(422),
    INTERNAL_ERROR(500);

    private final int httpStatus;

    ErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
