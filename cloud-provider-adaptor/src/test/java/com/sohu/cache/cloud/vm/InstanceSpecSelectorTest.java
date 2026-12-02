package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * InstanceSpecSelector 纯逻辑单元测试：覆盖显式规格、默认回落链、资格拒绝与无可用规格场景
 */
public class InstanceSpecSelectorTest {

    private final InstanceSpecSelector selector = new InstanceSpecSelector();
    private final VmRules rules = new VmRules(new CpaProperties.Vm());

    @Test
    public void honorsExplicitSpecAndRejectsUnknownOrIneligibleSpecs() {
        List<InstanceSpec> catalog = Arrays.asList(
                spec("dev-1vcpu-2gb", 1, 2048, "x86_64", false, "BELOW_FLOOR"),
                spec("dev-2vcpu-4gb", 2, 4096, "x86_64", true, null),
                spec("dev-2vcpu-4gb-arm", 2, 4096, "arm64", false, "ARCH_NOT_ALLOWED"),
                spec("dev-4vcpu-8gb", 4, 8192, "x86_64", true, null)
        );

        InstanceSpecSelector.SelectionResult ok = selector.select(catalog, "dev-4vcpu-8gb", "dev-2vcpu-4gb", rules);
        assertThat(ok.isOk()).isTrue();
        assertThat(ok.getSpec().getInstanceType()).isEqualTo("dev-4vcpu-8gb");

        InstanceSpecSelector.SelectionResult unknown = selector.select(catalog, "no-such-spec", null, rules);
        assertThat(unknown.isOk()).isFalse();
        assertThat(unknown.getMessage()).contains("不支持的实例规格");

        InstanceSpecSelector.SelectionResult floor = selector.select(catalog, "dev-1vcpu-2gb", null, rules);
        assertThat(floor.isOk()).isFalse();
        assertThat(floor.getMessage()).contains("vCPU");

        InstanceSpecSelector.SelectionResult arm = selector.select(catalog, "dev-2vcpu-4gb-arm", null, rules);
        assertThat(arm.isOk()).isFalse();
        assertThat(arm.getMessage()).contains("arm64");
    }

    @Test
    public void fallsBackThroughRoleDefaultGeneralDefaultYamlDefaultAndCheapestEligible() {
        List<InstanceSpec> catalog = Arrays.asList(
                spec("dev-1vcpu-2gb", 1, 2048, "x86_64", false, "BELOW_FLOOR"),
                spec("dev-4vcpu-8gb", 4, 8192, "x86_64", true, null),
                spec("dev-2vcpu-4gb", 2, 4096, "x86_64", true, null)
        );

        assertThat(selector.select(catalog, null, "dev-4vcpu-8gb", "dev-2vcpu-4gb", null, rules)
                .getSpec().getInstanceType()).isEqualTo("dev-4vcpu-8gb");
        assertThat(selector.select(catalog, null, "dev-1vcpu-2gb", "dev-2vcpu-4gb", null, rules)
                .getSpec().getInstanceType()).isEqualTo("dev-2vcpu-4gb");
        assertThat(selector.select(catalog, null, null, null, null, rules)
                .getSpec().getInstanceType()).isEqualTo("dev-2vcpu-4gb");

        InstanceSpecSelector.SelectionResult none = selector.select(
                Collections.singletonList(spec("dev-1vcpu-2gb", 1, 2048, "x86_64", false, "BELOW_FLOOR")),
                null, null, rules);
        assertThat(none.isOk()).isFalse();
        assertThat(none.getMessage()).contains("vCPU≥2");
    }

    private static InstanceSpec spec(String type, int cpu, int memMb, String arch, boolean eligible, String reason) {
        InstanceSpec s = new InstanceSpec();
        s.setInstanceType(type);
        s.setCpu(cpu);
        s.setMemoryMb(memMb);
        s.setMemoryGb((memMb + 1023) / 1024);
        s.setArch(arch);
        s.setEligible(eligible);
        s.setIneligibleReason(reason);
        s.setAvailableInZone(true);
        return s;
    }
}
