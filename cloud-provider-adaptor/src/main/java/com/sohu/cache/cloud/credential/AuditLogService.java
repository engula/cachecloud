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
        row.setClientIp(clientIp);
        row.setRequestId(MDC.get(RequestIdFilter.MDC_REQUEST_ID));
        auditLogDao.insert(row);
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen);
    }
}
