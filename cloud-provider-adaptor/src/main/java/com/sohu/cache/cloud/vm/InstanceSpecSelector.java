package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * 纯逻辑实例规格解析器（§3.7）：
 * 按 requested -> roleScope 默认 -> DEFAULT 默认 -> YAML 默认 -> 首个合规规格 顺序选择规格。
 */
@Component
public class InstanceSpecSelector {

    public SelectionResult select(List<InstanceSpec> catalog,
                                  String requested,
                                  String defaultType,
                                  VmRules rules) {
        return select(catalog, requested, defaultType, null, null, rules);
    }

    public SelectionResult select(List<InstanceSpec> catalog,
                                  String requested,
                                  String roleDefault,
                                  String generalDefault,
                                  String yamlDefault,
                                  VmRules rules) {
        if (catalog == null || catalog.isEmpty()) {
            return SelectionResult.fail("该可用区没有满足条件的实例规格 (vCPU≥" + (rules == null ? 2 : rules.getMinVcpu()) + ")");
        }

        // 1. 显式指定规格：必须存在且合规，不静默回落
        if (!isBlank(requested)) {
            InstanceSpec spec = findByType(catalog, requested.trim());
            if (spec == null) {
                return SelectionResult.fail("不支持的实例规格: " + requested.trim());
            }
            if (!spec.isEligible()) {
                return SelectionResult.fail(describeIneligible(spec, rules));
            }
            return SelectionResult.ok(spec);
        }

        // 2. 依次尝试默认链（roleScope -> DEFAULT -> YAML）
        String[] candidates = new String[]{roleDefault, generalDefault, yamlDefault};
        for (String candidate : candidates) {
            if (isBlank(candidate)) {
                continue;
            }
            InstanceSpec spec = findByType(catalog, candidate.trim());
            if (spec != null && spec.isEligible()) {
                return SelectionResult.ok(spec);
            }
        }

        // 3. 按 (cpu, memoryMb, instanceType) 升序选择最经济的合规规格
        InstanceSpec cheapest = null;
        Comparator<InstanceSpec> cmp = Comparator.comparingInt(InstanceSpec::getCpu)
                .thenComparingInt(InstanceSpec::getMemoryMb)
                .thenComparing(s -> s.getInstanceType() == null ? "" : s.getInstanceType());
        for (InstanceSpec spec : catalog) {
            if (spec != null && spec.isEligible()) {
                if (cheapest == null || cmp.compare(spec, cheapest) < 0) {
                    cheapest = spec;
                }
            }
        }
        if (cheapest != null) {
            return SelectionResult.ok(cheapest);
        }
        int minVcpu = rules == null ? 2 : rules.getMinVcpu();
        return SelectionResult.fail("该可用区没有满足条件的实例规格 (vCPU≥" + minVcpu + ")");
    }

    public static String describeIneligible(InstanceSpec spec, VmRules rules) {
        String reason = spec.getIneligibleReason();
        int minVcpu = rules == null ? 2 : rules.getMinVcpu();
        if ("BELOW_FLOOR".equals(reason)) {
            return "实例规格 " + spec.getInstanceType() + " 不满足最低配置要求 (vCPU=" + spec.getCpu() + " < " + minVcpu + ")";
        }
        if ("ARCH_NOT_ALLOWED".equals(reason)) {
            return "实例规格 " + spec.getInstanceType() + " 架构 " + spec.getArch() + " 未启用 (cpa.vm.allow-arm64=false)";
        }
        if ("FAMILY_NOT_ALLOWED".equals(reason)) {
            return "实例规格 " + spec.getInstanceType() + " 所属规格族 " + spec.getFamily() + " 不在允许白名单内";
        }
        if ("NOT_AVAILABLE_IN_ZONE".equals(reason)) {
            return "实例规格 " + spec.getInstanceType() + " 在目标可用区无库存或不可售";
        }
        return "实例规格 " + spec.getInstanceType() + " 不符合启动规则 (" + reason + ")";
    }

    private static InstanceSpec findByType(List<InstanceSpec> catalog, String type) {
        for (InstanceSpec spec : catalog) {
            if (spec != null && type.equals(spec.getInstanceType())) {
                return spec;
            }
        }
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public static final class SelectionResult {
        private final boolean ok;
        private final InstanceSpec spec;
        private final String message;

        private SelectionResult(boolean ok, InstanceSpec spec, String message) {
            this.ok = ok;
            this.spec = spec;
            this.message = message;
        }

        public static SelectionResult ok(InstanceSpec spec) {
            return new SelectionResult(true, spec, null);
        }

        public static SelectionResult fail(String message) {
            return new SelectionResult(false, null, message);
        }

        public boolean isOk() {
            return ok;
        }

        public InstanceSpec getSpec() {
            return spec;
        }

        public String getMessage() {
            return message;
        }
    }
}
