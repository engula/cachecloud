package com.sohu.cache.cloud.credential.dto;

import com.sohu.cache.cloud.provider.CallerIdentity;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 凭证主动校验结果
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VerifyResultVO {
    private boolean ok;
    private CallerIdentity identity;
    private String message;
}
