package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 区域级已导入 SSH 公钥对引用（仅包含名称与指纹，不含密钥内容）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SshKeyPairRef {
    private String name;
    private String fingerprint;
    private boolean imported;
}
