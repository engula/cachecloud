package com.sohu.cache.cloud.operation;

/**
 * 异步操作动作类型，携带资源类型、目标状态及是否需要轮询标记
 */
public enum OperationAction {

    CREATE_VM("VM", "RUNNING", true),
    START_VM("VM", "RUNNING", true),
    STOP_VM("VM", "STOPPED", true),
    REBOOT_VM("VM", "RUNNING", false),
    DELETE_VM("VM", "TERMINATED", true),
    CREATE_VPC("VPC", "AVAILABLE", true),
    DELETE_VPC("VPC", "TERMINATED", true),
    CREATE_SUBNET("SUBNET", "AVAILABLE", true),
    DELETE_SUBNET("SUBNET", "TERMINATED", true);

    private final String resourceType;
    private final String targetStatus;
    private final boolean polledOnCreate;

    OperationAction(String resourceType, String targetStatus, boolean polledOnCreate) {
        this.resourceType = resourceType;
        this.targetStatus = targetStatus;
        this.polledOnCreate = polledOnCreate;
    }

    public String getResourceType() {
        return resourceType;
    }

    public String getTargetStatus() {
        return targetStatus;
    }

    public boolean isPolledOnCreate() {
        return polledOnCreate;
    }
}
