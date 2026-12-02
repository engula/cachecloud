package com.sohu.cache.cloud.common;

import ch.qos.logback.classic.pattern.ExtendedThrowableProxyConverter;
import ch.qos.logback.classic.spi.IThrowableProxy;

/**
 * Logback 异常堆栈脱敏转换器（M6.5 / 设计 §10）：
 * 防止云 SDK / HTTP / JSON 异常消息及嵌套 cause 堆栈中夹带密钥、签名或令牌时绕过 %maskedMsg 直接落盘。
 */
public class SecretMaskingThrowableConverter extends ExtendedThrowableProxyConverter {

    @Override
    protected String throwableProxyToString(IThrowableProxy tp) {
        return SecretMaskingConverter.mask(super.throwableProxyToString(tp));
    }
}
