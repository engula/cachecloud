package com.sohu.cache.cloud.credential.entity;

import lombok.Data;

import java.util.Date;

/**
 * cloud_audit_log 表持久化实体（仅记录脱敏后的访问审计摘要）
 */
@Data
public class CloudAuditLog {

    private Long id;
    private String clientKey;
    private String action;
    private String resourceType;
    private String resourceId;
    private String detail;
    private String clientIp;
    private String requestId;
    private Date createTime;
}
