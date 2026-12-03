package com.sohu.cache.cloud.provider.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 默认安全组规格
 *
 * <p>{@code intraCidrs} 是本次部署涉及的全部子网 CIDR（多可用区/多子网时每个子网一条组内互访规则），
 * 单个子网时列表只有一个元素。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SecurityGroupSpec {
    private String name;
    private List<String> sshCidrs;
    private List<String> redisCidrs;
    private List<String> intraCidrs;
}
