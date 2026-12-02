package com.sohu.cache.cloud.network.dao;

import com.sohu.cache.cloud.network.entity.CloudSubnet;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * cloud_subnet 表 MyBatis DAO
 */
public interface CloudSubnetDao {

    int insert(CloudSubnet subnet);

    int updateById(CloudSubnet subnet);

    int updateStatus(@Param("id") Long id, @Param("status") String status);

    CloudSubnet selectById(@Param("id") Long id);

    CloudSubnet selectByCloudId(@Param("providerCode") String providerCode,
                                @Param("regionId") String regionId,
                                @Param("subnetId") String subnetId);

    List<CloudSubnet> selectByVpc(@Param("providerCode") String providerCode,
                                  @Param("regionId") String regionId,
                                  @Param("vpcId") String vpcId);

    long countByVpc(@Param("providerCode") String providerCode,
                    @Param("regionId") String regionId,
                    @Param("vpcId") String vpcId);

    List<CloudSubnet> selectPage(@Param("credentialId") Long credentialId,
                                 @Param("regionId") String regionId,
                                 @Param("vpcId") String vpcId,
                                 @Param("zoneId") String zoneId,
                                 @Param("offset") int offset,
                                 @Param("limit") int limit);

    long countPage(@Param("credentialId") Long credentialId,
                   @Param("regionId") String regionId,
                   @Param("vpcId") String vpcId,
                   @Param("zoneId") String zoneId);

    int deleteById(@Param("id") Long id);
}
