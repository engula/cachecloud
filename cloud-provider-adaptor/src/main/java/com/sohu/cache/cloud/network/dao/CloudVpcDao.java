package com.sohu.cache.cloud.network.dao;

import com.sohu.cache.cloud.network.entity.CloudVpc;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * cloud_vpc 表 MyBatis DAO
 */
public interface CloudVpcDao {

    int insert(CloudVpc vpc);

    int updateById(CloudVpc vpc);

    int updateStatus(@Param("id") Long id, @Param("status") String status);

    CloudVpc selectById(@Param("id") Long id);

    CloudVpc selectByCloudId(@Param("providerCode") String providerCode,
                             @Param("regionId") String regionId,
                             @Param("vpcId") String vpcId);

    List<CloudVpc> selectPage(@Param("credentialId") Long credentialId,
                              @Param("regionId") String regionId,
                              @Param("vpcId") String vpcId,
                              @Param("offset") int offset,
                              @Param("limit") int limit);

    long countPage(@Param("credentialId") Long credentialId,
                   @Param("regionId") String regionId,
                   @Param("vpcId") String vpcId);

    int deleteById(@Param("id") Long id);
}
