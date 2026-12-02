package com.sohu.cache.web.vo.cloud;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.Map;

/**
 * 适配器 GET /v1/launch-settings 聚合响应（已保存配置 + 合并后的生效默认值 + 机型准入规则）
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class LaunchSettingsBundleVO {
    private LaunchSettingVO saved;
    private LaunchSettingVO effective;
    private Map<String, Object> vmRules;
}
