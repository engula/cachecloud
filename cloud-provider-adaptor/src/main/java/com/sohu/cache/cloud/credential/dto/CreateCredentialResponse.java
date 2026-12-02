package com.sohu.cache.cloud.credential.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 创建凭证响应（仅返回 id 与 ASSUME_ROLE 自动生成的 externalId；toString 排除 externalId）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "externalId")
public class CreateCredentialResponse {
    private Long id;
    private String externalId;
}
