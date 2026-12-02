package com.sohu.cache.cloud.vm.dao;

import com.sohu.cache.cloud.vm.entity.CloudVm;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * cloud_vm 表 MyBatis DAO
 */
public interface CloudVmDao {

    int insert(CloudVm vm);

    int updateSelective(CloudVm vm);

    int updateStatusByIds(@Param("ids") List<Long> ids,
                          @Param("status") String status,
                          @Param("targetStatus") String targetStatus);

    int clearTargetStatusByIds(@Param("ids") List<Long> ids);

    int updateHostPoolStatus(@Param("id") Long id, @Param("hostPoolStatus") String hostPoolStatus);

    CloudVm selectById(@Param("id") Long id);

    List<CloudVm> selectByIds(@Param("ids") List<Long> ids);

    List<CloudVm> selectByCreateOperationId(@Param("createOperationId") Long createOperationId);

    CloudVm selectByPrivateIp(@Param("privateIp") String privateIp);

    CloudVm selectByCloudId(@Param("providerCode") String providerCode,
                            @Param("regionId") String regionId,
                            @Param("instanceId") String instanceId);

    List<CloudVm> selectByCredentialAndRegion(@Param("credentialId") Long credentialId,
                                              @Param("regionId") String regionId);

    List<CloudVm> selectPage(@Param("credentialId") Long credentialId,
                             @Param("regionId") String regionId,
                             @Param("zoneId") String zoneId,
                             @Param("placementRole") String placementRole,
                             @Param("status") String status,
                             @Param("ip") String ip,
                             @Param("hostPoolStatus") String hostPoolStatus,
                             @Param("offset") int offset,
                             @Param("limit") int limit);

    long countPage(@Param("credentialId") Long credentialId,
                   @Param("regionId") String regionId,
                   @Param("zoneId") String zoneId,
                   @Param("placementRole") String placementRole,
                   @Param("status") String status,
                   @Param("ip") String ip,
                   @Param("hostPoolStatus") String hostPoolStatus);

    long countActiveByVpc(@Param("providerCode") String providerCode,
                          @Param("regionId") String regionId,
                          @Param("vpcId") String vpcId);

    long countActiveBySubnet(@Param("providerCode") String providerCode,
                             @Param("regionId") String regionId,
                             @Param("subnetId") String subnetId);

    int deleteByIds(@Param("ids") List<Long> ids);
}
