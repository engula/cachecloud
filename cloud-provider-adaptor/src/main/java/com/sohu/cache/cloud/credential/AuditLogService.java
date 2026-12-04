package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.credential.dao.CloudAuditLogDao;
import com.sohu.cache.cloud.credential.entity.CloudAuditLog;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

/**
 * 凭证与配置访问审计日志服务（写入 cloud_audit_log，仅允许记录脱敏摘要）
 */
@Service
public class AuditLogService {

    /** cloud_audit_log.request_id 列宽，超长会被 MySQL 拒绝（1406） */
    private static final int REQUEST_ID_MAX_LEN = 64;
    /** cloud_audit_log.client_ip 列宽，超长会被 MySQL 拒绝（1406） */
    private static final int CLIENT_IP_MAX_LEN = 64;

    private final CloudAuditLogDao auditLogDao;

    public AuditLogService(CloudAuditLogDao auditLogDao) {
        this.auditLogDao = auditLogDao;
    }

    public void log(String clientKey,
                    String action,
                    String resourceType,
                    String resourceId,
                    String maskedDetail,
                    String clientIp) {
        CloudAuditLog row = new CloudAuditLog();
        row.setClientKey(clientKey == null || clientKey.trim().isEmpty() ? "system" : clientKey);
        row.setAction(action);
        row.setResourceType(resourceType);
        row.setResourceId(resourceId);
        row.setDetail(truncate(maskedDetail, 512));
        row.setClientIp(truncate(clientIp, CLIENT_IP_MAX_LEN));
        row.setRequestId(truncate(MDC.get(RequestIdFilter.MDC_REQUEST_ID), REQUEST_ID_MAX_LEN));
        auditLogDao.insert(row);
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen);
    }
}
