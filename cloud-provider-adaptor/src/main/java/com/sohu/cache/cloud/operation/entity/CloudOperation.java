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
}
