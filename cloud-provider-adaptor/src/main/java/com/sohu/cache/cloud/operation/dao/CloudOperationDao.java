package com.sohu.cache.cloud.operation.dao;

import com.sohu.cache.cloud.operation.entity.CloudOperation;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * cloud_operation 表 MyBatis DAO
 */
public interface CloudOperationDao {

    int insert(CloudOperation operation);

    int updateAfterSubmit(@Param("id") Long id,
                          @Param("status") String status,
                          @Param("resourceId") String resourceId,
                          @Param("providerRequestId") String providerRequestId,
                          @Param("providerTaskId") String providerTaskId,
                          @Param("resultJson") String resultJson,
                          @Param("finishTime") Date finishTime);

    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("errorCode") String errorCode,
                     @Param("errorMessage") String errorMessage,
                     @Param("resultJson") String resultJson,
                     @Param("finishTime") Date finishTime);

    int touch(@Param("id") Long id);

    CloudOperation selectById(@Param("id") Long id);

    List<CloudOperation> selectByIds(@Param("ids") List<Long> ids);

    List<CloudOperation> selectRunning(@Param("limit") int limit);

    List<CloudOperation> selectPage(@Param("status") String status,
                                    @Param("resourceType") String resourceType,
                                    @Param("resourceId") String resourceId,
                                    @Param("offset") int offset,
                                    @Param("limit") int limit);

    long countPage(@Param("status") String status,
                   @Param("resourceType") String resourceType,
                   @Param("resourceId") String resourceId);

    long countRunningByResource(@Param("resourceType") String resourceType,
                                @Param("resourceId") String resourceId);

    int isRunning(@Param("id") Long id);
}
