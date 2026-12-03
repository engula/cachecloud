package com.sohu.cache.cloud.operation;

/**
 * cloud_operation.error_code 的 CPA 级错误码词汇表
 *
 * <p>取值规则：
 * <ul>
 *   <li>CPA 自身的校验失败：直接使用 {@code ErrorCode} 枚举名（如 INVALID_PARAM、CONFLICT、CREDENTIAL_EXPIRED）</li>
 *   <li>操作整体超时：使用包内常量 {@link #TIMEOUT}
 *       （与设计文档「{@code FAILED(TIMEOUT)}」一致；{@code ErrorCode} 位于 common 包，不在本次改动范围内，
 *       故不在其中新增枚举常量）</li>
 *   <li>厂商原始错误码：保持厂商侧的原始错误码（如 {@code ImageNotFound}、{@code StartFailed}），
 *       厂商错误文本同时写入 error_message。厂商错误码由厂商定义、与 ErrorCode 命名空间不同，
 *       不做前缀改写，以保持既有对外契约（cachecloud-web 按原始码打印日志）</li>
 * </ul>
 */
public final class OperationErrorCode {

    /**
     * 操作整体超时（依据 create_time 与 cpa.operation.timeout-minutes 判定）
     */
    public static final String TIMEOUT = "TIMEOUT";

    private OperationErrorCode() {
    }
}
