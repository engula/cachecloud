package com.sohu.cache.cloud.provider;

/**
 * 云厂商或本地后端调用异常，由 GlobalExceptionHandler 映射为 422 PROVIDER_ERROR
 */
public class ProviderException extends RuntimeException {

    private final String providerCode;
    private final String providerErrorCode;
    private final String providerMessage;
    private final String providerRequestId;
    private final boolean throttling;

    public ProviderException(String providerCode, String providerErrorCode, String providerMessage) {
        this(providerCode, providerErrorCode, providerMessage, null, false, null);
    }

    public ProviderException(String providerCode,
                             String providerErrorCode,
                             String providerMessage,
                             String providerRequestId,
                             boolean throttling) {
        this(providerCode, providerErrorCode, providerMessage, providerRequestId, throttling, null);
    }

    public ProviderException(String providerCode,
                             String providerErrorCode,
                             String providerMessage,
                             String providerRequestId,
                             boolean throttling,
                             Throwable cause) {
        super(providerMessage, cause);
        this.providerCode = providerCode;
        this.providerErrorCode = providerErrorCode;
        this.providerMessage = providerMessage;
        this.providerRequestId = providerRequestId;
        this.throttling = throttling;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public String getProviderErrorCode() {
        return providerErrorCode;
    }

    public String getProviderMessage() {
        return providerMessage;
    }

    public String getProviderRequestId() {
        return providerRequestId;
    }

    public boolean isThrottling() {
        return throttling;
    }
}
