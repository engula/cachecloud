package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 默认安全组规格
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SecurityGroupSpec {
    private String name;
    private List<String> sshCidrs;
    private List<String> redisCidrs;
    private String intraCidr;
}
