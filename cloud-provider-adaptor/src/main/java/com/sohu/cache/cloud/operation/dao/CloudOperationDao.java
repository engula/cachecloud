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

    /**
     * 查询滞留的 PENDING 操作（提交后未能在超时窗口内进入 RUNNING/SUCCESS/FAILED）
     */
    List<CloudOperation> selectStalePending(@Param("olderThan") Date olderThan,
                                            @Param("limit") int limit);

    /**
     * 查询已超过整体超时时间但仍处于 RUNNING 的操作（超时判定只依赖 create_time，无需轮询厂商）
     */
    List<CloudOperation> selectTimedOutRunning(@Param("olderThan") Date olderThan,
                                               @Param("limit") int limit);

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
