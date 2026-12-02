package com.sohu.cache.cloud.vm.dto;

import lombok.Data;

import java.util.List;

/**
 * GET /v1/launch-settings 聚合响应：含各角色已保存记录、合并后生效配置及当前 VmRules 规则摘要
 */
@Data
public class LaunchSettingsBundleVO {
    private List<LaunchSettingVO> settings;
    private LaunchSettingVO effective;
    private RulesVO rules;

    @Data
    public static class RulesVO {
        private int minVcpu;
        private boolean allowArm64;
        private List<String> allowedFamilies;
    }
}
