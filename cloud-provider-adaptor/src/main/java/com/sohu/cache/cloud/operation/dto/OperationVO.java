package com.sohu.cache.cloud.operation.dto;

import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 异步操作对外视图对象
 */
@Data
public class OperationVO {
    private Long id;
    private Long credentialId;
    private String providerCode;
    private String regionId;
    private String resourceType;
    private String resourceId;
    private String action;
    private String status;
    private String targetStatus;
    private List<Long> vmIds;
    private String providerRequestId;
    private String providerTaskId;
    private String errorCode;
    private String errorMessage;
    private String createdBy;
    private Date createTime;
    private Date updateTime;
    private Date finishTime;
}
