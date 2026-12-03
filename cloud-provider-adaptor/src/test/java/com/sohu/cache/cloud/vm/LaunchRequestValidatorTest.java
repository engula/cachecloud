package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.SaveLaunchSettingRequest;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * LaunchRequestValidator 纯逻辑单元测试：覆盖一次性汇总全部问题、子网-可用区一致性、STRICT 反亲和与默认项保存校验
 */
public class LaunchRequestValidatorTest {

    private final LaunchRequestValidator validator = new LaunchRequestValidator();
    private final VmRules rules = new VmRules(new CpaProperties.Vm());

    @Test
    public void collectsAllProblemsAtOnceForInvalidLaunchRequest() {
        CreateVmRequest req = new CreateVmRequest();
        req.setRegionId("local");
        req.setVpcId("vpc-local");
        req.setCount(15);
        req.setChargeType("PrePaid");
        req.setSystemDiskGb(5);
        req.setNamePrefix("-bad-prefix");
        req.setInstanceType("dev-1vcpu-2gb");
        req.setImageId("missing-image");

        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-2"); // 子网与可用区不匹配
        zp.setReplicaZoneIds(Collections.singletonList("devnet-1")); // STRICT 下与主可用区重合
        zp.setReplicaSubnetIds(Collections.singletonList("subnet-devnet-2"));
        zp.setAffinityMode("STRICT_ROLE_ZONE");
        req.setZonePlan(zp);

        List<ZonePlanner.VmPlacementSlot> slots = new ZonePlanner().planSlots(2, zp, null, null, null, null, null);
        Map<String, List<InstanceSpec>> catalog = new HashMap<String, List<InstanceSpec>>();
        catalog.put("devnet-1", Collections.singletonList(ineligibleSpec("dev-1vcpu-2gb", 1, "BELOW_FLOOR")));
        Map<String, Subnet> subnets = new HashMap<String, Subnet>();
        subnets.put("subnet-devnet-2", new Subnet("subnet-devnet-2", "vpc-local", "devnet-2", "sub2", "172.28.0.0/24", 100));
        Set<String> validZones = new HashSet<String>(Arrays.asList("devnet-1", "devnet-2"));
        List<Image> images = Collections.singletonList(new Image("cpa-dev-vm:ubuntu-22.04", "Ubuntu 22.04", "ubuntu", "22.04", "x86_64"));

        List<String> problems = validator.validate(req, slots, catalog, images, subnets, validZones, rules);

        assertThat(problems.size()).isGreaterThanOrEqualTo(6);
        assertThat(problems).anyMatch(p -> p.contains("count"));
        assertThat(problems).anyMatch(p -> p.contains("PostPaid"));
        assertThat(problems).anyMatch(p -> p.contains("STRICT_ROLE_ZONE"));
        assertThat(problems).anyMatch(p -> p.contains("不一致"));
        assertThat(problems).anyMatch(p -> p.contains("dev-1vcpu-2gb"));
        assertThat(problems).anyMatch(p -> p.contains("missing-image"));
    }

    @Test
    public void rejectsImageArchMismatchAndValidatesLaunchDefaults() {
        SaveLaunchSettingRequest bad = new SaveLaunchSettingRequest();
        bad.setCredentialId(1L);
        bad.setRegionId("local");
        bad.setRoleScope("DATA");
        bad.setInstanceType("dev-2vcpu-4gb");
        bad.setImageId("img-arm");
        bad.setZoneId("devnet-1");

        InstanceSpec x86 = new InstanceSpec();
        x86.setInstanceType("dev-2vcpu-4gb");
        x86.setCpu(2);
        x86.setMemoryMb(4096);
        x86.setArch("x86_64");
        x86.setEligible(true);

        Map<String, List<InstanceSpec>> catalog = Collections.singletonMap("devnet-1", Collections.singletonList(x86));
        List<Image> images = Collections.singletonList(new Image("img-arm", "Ubuntu ARM", "ubuntu", "22.04", "arm64"));
        Set<String> validZones = Collections.singleton("devnet-1");

        List<String> problems = validator.validateLaunchDefaults(bad, catalog, images, Collections.<String, Subnet>emptyMap(), validZones, rules);
        assertThat(problems).anyMatch(p -> p.contains("架构"));
    }

    @Test
    public void validatesReplicaSubnetExistenceAndZoneMatchInZonePlan() {
        SaveLaunchSettingRequest req = new SaveLaunchSettingRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setRoleScope("DATA");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");

        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-1");
        zp.setReplicaZoneIds(Arrays.asList("devnet-2", "devnet-2"));
        zp.setReplicaSubnetIds(Arrays.asList("subnet-missing", "subnet-devnet-1")); // 不存在 + 跨可用区
        zp.setAffinityMode("STRICT_ROLE_ZONE");
        req.setZonePlan(zp);

        InstanceSpec ok = new InstanceSpec();
        ok.setInstanceType("dev-2vcpu-4gb");
        ok.setCpu(2);
        ok.setMemoryMb(4096);
        ok.setArch("x86_64");
        ok.setEligible(true);
        Map<String, List<InstanceSpec>> catalog = Collections.singletonMap("", Collections.singletonList(ok));
        List<Image> images = Collections.singletonList(new Image("cpa-dev-vm:ubuntu-22.04", "Ubuntu", "ubuntu", "22.04", "x86_64"));
        Map<String, Subnet> subnets = new HashMap<String, Subnet>();
        subnets.put("subnet-devnet-1", new Subnet("subnet-devnet-1", "vpc-local", "devnet-1", "s1", "10.0.1.0/24", 100));
        subnets.put("subnet-devnet-2", new Subnet("subnet-devnet-2", "vpc-local", "devnet-2", "s2", "10.0.2.0/24", 100));
        Set<String> validZones = new HashSet<String>(Arrays.asList("devnet-1", "devnet-2"));

        List<String> problems = validator.validateLaunchDefaults(req, catalog, images, subnets, validZones, rules);
        assertThat(problems).anyMatch(p -> p.contains("replicaSubnetIds[0]") && p.contains("不存在"));
        assertThat(problems).anyMatch(p -> p.contains("replicaSubnetIds[1]") && p.contains("不一致"));
    }

    @Test
    public void validatesRegionalGcpSubnetRequiresExplicitZoneAndAllowsMultiZoneLaunch() {
        InstanceSpec ok = new InstanceSpec();
        ok.setInstanceType("e2-standard-2");
        ok.setCpu(2);
        ok.setMemoryMb(8192);
        ok.setArch("x86_64");
        ok.setEligible(true);
        Map<String, List<InstanceSpec>> catalog = new HashMap<String, List<InstanceSpec>>();
        catalog.put("us-central1-a", Collections.singletonList(ok));
        catalog.put("us-central1-b", Collections.singletonList(ok));
        List<Image> images = Collections.singletonList(new Image("projects/ubuntu-os-cloud/global/images/u22", "u22", "ubuntu", "22.04", "x86_64"));
        // GCP 区域级子网：zoneId 为 null / ""
        Map<String, Subnet> subnets = Collections.singletonMap("sub-central",
                new Subnet("sub-central", "prod-vpc", null, "sub-central", "10.128.0.0/20", 4092));
        Set<String> validZones = new HashSet<String>(Arrays.asList("us-central1-a", "us-central1-b"));

        // 1. 区域级子网未显式指定 zoneId -> 400 校验报错
        CreateVmRequest missingZone = new CreateVmRequest();
        missingZone.setRegionId("us-central1");
        missingZone.setVpcId("prod-vpc");
        missingZone.setSubnetId("sub-central");
        missingZone.setInstanceType("e2-standard-2");
        missingZone.setImageId("projects/ubuntu-os-cloud/global/images/u22");
        missingZone.setCount(1);
        List<ZonePlanner.VmPlacementSlot> badSlots = Collections.singletonList(
                new ZonePlanner.VmPlacementSlot(0, "ANY", 0, null, "sub-central"));
        List<String> badProblems = validator.validate(missingZone, badSlots, catalog, images, subnets, validZones, rules);
        assertThat(badProblems).anyMatch(p -> p.contains("缺少可用区 zoneId"));

        // 2. 同一区域级子网跨 us-central1-a 与 us-central1-b 显式调度 -> 0 错误
        List<ZonePlanner.VmPlacementSlot> okSlots = Arrays.asList(
                new ZonePlanner.VmPlacementSlot(0, "PRIMARY", 0, "us-central1-a", "sub-central"),
                new ZonePlanner.VmPlacementSlot(1, "REPLICA", 0, "us-central1-b", "sub-central"));
        List<String> okProblems = validator.validate(missingZone, okSlots, catalog, images, subnets, validZones, rules);
        assertThat(okProblems).isEmpty();
    }

    @Test
    public void rejectsZonePlanWhoseReplicaZoneCountDoesNotMatchReplicasPerPrimary() {
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-1");
        zp.setReplicaZoneIds(Arrays.asList("devnet-2", "devnet-3"));
        zp.setReplicaSubnetIds(Arrays.asList("subnet-devnet-2", "subnet-devnet-3"));
        zp.setReplicasPerPrimary(1);
        zp.setAffinityMode("ANTI_AFFINITY");
        SaveLaunchSettingRequest req = launchDefaultsRequest(zp);
        req.setRoleScope("DATA");

        List<String> problems = validator.validateLaunchDefaults(req, catalog(), images(), subnets(), validZones(), rules);

        assertThat(problems).anyMatch(p -> p.contains("replicasPerPrimary"));
    }

    @Test
    public void rejectsAntiAffinityZonePlanWithReplicaZoneEqualToPrimaryZone() {
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-1");
        zp.setReplicaZoneIds(Collections.singletonList("devnet-1"));
        zp.setReplicaSubnetIds(Collections.singletonList("subnet-devnet-1"));
        zp.setReplicasPerPrimary(1);
        zp.setAffinityMode("ANTI_AFFINITY");
        SaveLaunchSettingRequest req = launchDefaultsRequest(zp);
        req.setRoleScope("DATA");

        List<String> problems = validator.validateLaunchDefaults(req, catalog(), images(), subnets(), validZones(), rules);

        assertThat(problems).anyMatch(p -> p.contains("ANTI_AFFINITY") && p.contains("devnet-1"));
    }

    @Test
    public void rejectsAntiAffinityZonePlanWithoutReplicaZones() {
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-1");
        zp.setReplicasPerPrimary(1);
        zp.setAffinityMode("ANTI_AFFINITY");
        SaveLaunchSettingRequest req = launchDefaultsRequest(zp);
        req.setRoleScope("DATA");

        List<String> problems = validator.validateLaunchDefaults(req, catalog(), images(), subnets(), validZones(), rules);

        assertThat(problems).anyMatch(p -> p.contains("ANTI_AFFINITY") && p.contains("replicaZoneIds"));
    }

    @Test
    public void acceptsPrimaryRoleScopeInLaunchDefaults() {
        SaveLaunchSettingRequest req = new SaveLaunchSettingRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setRoleScope("PRIMARY");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");

        List<String> problems = validator.validateLaunchDefaults(req, catalog(), images(), subnets(), validZones(), rules);

        assertThat(problems).noneMatch(p -> p.contains("roleScope"));
    }

    private static SaveLaunchSettingRequest launchDefaultsRequest(CreateVmRequest.ZonePlan zp) {
        SaveLaunchSettingRequest req = new SaveLaunchSettingRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setZonePlan(zp);
        return req;
    }

    private static Map<String, List<InstanceSpec>> catalog() {
        InstanceSpec ok = new InstanceSpec();
        ok.setInstanceType("dev-2vcpu-4gb");
        ok.setCpu(2);
        ok.setMemoryMb(4096);
        ok.setArch("x86_64");
        ok.setEligible(true);
        return Collections.singletonMap("", Collections.singletonList(ok));
    }

    private static List<Image> images() {
        return Collections.singletonList(new Image("cpa-dev-vm:ubuntu-22.04", "Ubuntu", "ubuntu", "22.04", "x86_64"));
    }

    private static Map<String, Subnet> subnets() {
        Map<String, Subnet> subnets = new HashMap<String, Subnet>();
        subnets.put("subnet-devnet-1", new Subnet("subnet-devnet-1", "vpc-local", "devnet-1", "s1", "10.0.1.0/24", 100));
        subnets.put("subnet-devnet-2", new Subnet("subnet-devnet-2", "vpc-local", "devnet-2", "s2", "10.0.2.0/24", 100));
        subnets.put("subnet-devnet-3", new Subnet("subnet-devnet-3", "vpc-local", "devnet-3", "s3", "10.0.3.0/24", 100));
        return subnets;
    }

    private static Set<String> validZones() {
        return new HashSet<String>(Arrays.asList("devnet-1", "devnet-2", "devnet-3"));
    }

    private static InstanceSpec ineligibleSpec(String type, int cpu, String reason) {
        InstanceSpec s = new InstanceSpec();
        s.setInstanceType(type);
        s.setCpu(cpu);
        s.setMemoryMb(2048);
        s.setArch("x86_64");
        s.setEligible(false);
        s.setIneligibleReason(reason);
        return s;
    }
}
