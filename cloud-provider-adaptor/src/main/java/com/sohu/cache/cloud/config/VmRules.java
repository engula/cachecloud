package com.sohu.cache.cloud.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 供纯启动校验/规格选择规则消费的只读机型规则视图
 */
@Component
public class VmRules {

    private final CpaProperties.Vm vm;

    @Autowired
    public VmRules(CpaProperties properties) {
        this.vm = properties.getVm();
    }

    public VmRules(CpaProperties.Vm vm) {
        this.vm = vm;
    }

    public int getMinVcpu() {
        return vm.getMinVcpu();
    }

    public boolean isAllowArm64() {
        return vm.isAllowArm64();
    }

    public List<String> allowedFamilies(String providerCode) {
        if (providerCode == null) {
            return Collections.emptyList();
        }
        Map<String, List<String>> map = vm.getAllowedFamilies();
        if (map == null || !map.containsKey(providerCode) || map.get(providerCode) == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(map.get(providerCode));
    }

    public String defaultInstanceType(String providerCode) {
        if (providerCode == null) {
            return null;
        }
        Map<String, String> map = vm.getDefaultInstanceType();
        return map == null ? null : map.get(providerCode);
    }

    public int getMinDiskGb() {
        return vm.getMinDiskGb();
    }

    public int getMaxDiskGb() {
        return vm.getMaxDiskGb();
    }
}
