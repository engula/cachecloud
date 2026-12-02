package com.sohu.cache.cloud.credential.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 创建凭证响应（仅返回 id 与 ASSUME_ROLE 自动生成的 externalId）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CreateCredentialResponse {
    private Long id;
    private String externalId;
}
