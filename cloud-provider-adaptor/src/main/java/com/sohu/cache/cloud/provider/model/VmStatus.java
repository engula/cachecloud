package com.sohu.cache.cloud.provider.model;

/**
 * 归一化云主机生命周期状态
 */
public enum VmStatus {
    PENDING,
    STARTING,
    RUNNING,
    REBOOTING,
    STOPPING,
    STOPPED,
    TERMINATING,
    TERMINATED,
    UNKNOWN;

    public boolean isTerminal() {
        return this == RUNNING || this == STOPPED || this == TERMINATED || this == UNKNOWN;
    }

    public boolean isInProgress() {
        return !isTerminal();
    }
}
