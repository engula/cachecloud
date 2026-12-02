package com.sohu.cache.cloud.credential.dao;

import com.sohu.cache.cloud.credential.entity.CloudCredential;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * cloud_credential 表 MyBatis DAO
 */
public interface CloudCredentialDao {

    int insert(CloudCredential credential);

    int updateSelective(CloudCredential credential);

    int updateById(CloudCredential credential);

    CloudCredential selectById(@Param("id") Long id);

    CloudCredential selectByName(@Param("name") String name);

    CloudCredential selectByFingerprint(@Param("providerCode") String providerCode,
                                        @Param("secretFingerprint") String secretFingerprint);

    List<CloudCredential> selectPage(@Param("providerCode") String providerCode,
                                     @Param("authType") String authType,
                                     @Param("offset") int offset,
                                     @Param("limit") int limit);

    long countPage(@Param("providerCode") String providerCode,
                   @Param("authType") String authType);

    int updateVerifyResult(@Param("id") Long id,
                           @Param("identityArn") String identityArn,
                           @Param("lastVerifyTime") Date lastVerifyTime,
                           @Param("lastVerifyOk") Integer lastVerifyOk,
                           @Param("lastVerifyMessage") String lastVerifyMessage);

    long countActiveReferences(@Param("id") Long id);

    int deleteById(@Param("id") Long id);
}
