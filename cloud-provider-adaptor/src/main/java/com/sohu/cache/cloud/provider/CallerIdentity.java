package com.sohu.cache.cloud.provider;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 云上调用者身份（GetCallerIdentity 结果）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CallerIdentity {
    private String accountId;
    private String userId;
    private String arn;
}
