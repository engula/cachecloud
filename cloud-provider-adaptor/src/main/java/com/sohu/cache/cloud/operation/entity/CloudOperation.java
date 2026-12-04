package com.sohu.cache.cloud.operation.entity;

import lombok.Data;

import java.util.Date;

/**
 * cloud_operation 表持久化实体
 */
@Data
public class CloudOperation {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String resourceType;
    private String resourceId;
    private String action;
    private String status;
    private String targetStatus;
    private String providerRequestId;
    private String providerTaskId;
    private String requestJson;
    private String resultJson;
    private String errorCode;
    private String errorMessage;
    private String createdBy;
    private Date createTime;
    private Date updateTime;
    private Date finishTime;

    /**
     * 操作存活秒数，由数据库计算（{@code TIMESTAMPDIFF(SECOND, create_time, NOW())}）。
     *
     * <p>不用 Java 侧回读的 create_time 做超时判定：JDBC 的 serverTimezone 与 MySQL 服务器时区
     * 不一致时回读时间戳会整体平移（本地开发栈就是这样），会把刚创建的操作误判成超时。</p>
     */
    private Long elapsedSeconds;
}
