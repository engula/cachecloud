package com.sohu.cache.cloud.vm.dao;

import com.sohu.cache.cloud.vm.entity.CloudLaunchSetting;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * cloud_launch_setting 表 MyBatis DAO
 */
public interface CloudLaunchSettingDao {

    int insert(CloudLaunchSetting setting);

    int updateById(CloudLaunchSetting setting);

    CloudLaunchSetting selectOne(@Param("credentialId") Long credentialId,
                                 @Param("regionId") String regionId,
                                 @Param("roleScope") String roleScope);

    List<CloudLaunchSetting> selectByCredentialAndRegion(@Param("credentialId") Long credentialId,
                                                         @Param("regionId") String regionId);
}
