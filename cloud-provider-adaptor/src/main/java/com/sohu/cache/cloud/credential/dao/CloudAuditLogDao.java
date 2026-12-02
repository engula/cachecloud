package com.sohu.cache.cloud.credential.dao;

import com.sohu.cache.cloud.credential.entity.CloudAuditLog;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * cloud_audit_log 表 MyBatis DAO
 */
public interface CloudAuditLogDao {

    int insert(CloudAuditLog log);

    List<CloudAuditLog> selectPage(@Param("resourceType") String resourceType,
                                   @Param("resourceId") String resourceId,
                                   @Param("offset") int offset,
                                   @Param("limit") int limit);
}
