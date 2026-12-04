package com.sohu.cache.cloud.provider.aws;

import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.provider.model.Zone;
import software.amazon.awssdk.services.ec2.model.AvailabilityZone;
import software.amazon.awssdk.services.ec2.model.Instance;
import software.amazon.awssdk.services.ec2.model.InstanceTypeInfo;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * AWS SDK v2 模型到归一化 SPI 模型的纯转换器（无网络调用、无副作用，§3.9 & §3.10）
 */
public final class AwsModelMapper {

    private static final Set<String> THROTTLING_CODES = new HashSet<String>(Arrays.asList(
            "RequestLimitExceeded",
            "Throttling",
            "ThrottlingException",
            "TooManyRequestsException",
            "RequestThrottled",
            "RequestThrottledException",
            "EC2ThrottledException",
            "ServiceUnavailable"
    ));

    private AwsModelMapper() {
    }

    public static VmStatus toVmStatus(String stateName, OperationAction action) {
        if (isBlank(stateName)) {
            return VmStatus.UNKNOWN;
        }
        String norm = stateName.trim().toLowerCase(Locale.ROOT);
        if ("pending".equals(norm)) {
            return action == OperationAction.START_VM ? VmStatus.STARTING : VmStatus.PENDING;
        }
        if ("running".equals(norm)) {
            return VmStatus.RUNNING;
        }
        if ("stopping".equals(norm)) {
            return VmStatus.STOPPING;
        }
        if ("shutting-down".equals(norm)) {
            return VmStatus.TERMINATING;
        }
        if ("stopped".equals(norm)) {
            return VmStatus.STOPPED;
        }
        if ("terminated".equals(norm)) {
            return VmStatus.TERMINATED;
        }
        return VmStatus.UNKNOWN;
    }

    public static boolean isThrottlingError(String errorCode, int httpStatusCode) {
        if (httpStatusCode == 429 || httpStatusCode == 503) {
            return true;
        }
        if (isBlank(errorCode)) {
            return false;
        }
        String trimmed = errorCode.trim();
        return THROTTLING_CODES.contains(trimmed) || trimmed.contains("Throttl");
    }

    public static String extractShortFamily(String instanceType) {
        if (isBlank(instanceType)) {
            return "";
        }
        String trimmed = instanceType.trim();
        int dot = trimmed.indexOf('.');
        return dot > 0 ? trimmed.substring(0, dot) : trimmed;
    }

    public static String classifyCategory(String shortFamily) {
        if (isBlank(shortFamily)) {
            return "general";
        }
        String family = shortFamily.trim().toLowerCase(Locale.ROOT);
        // i3/i3en/i4 为本地 NVMe 存储优化型（实例存储），d3/d3en/d4 为本地 HDD 密集存储优化型，都不属于内存优化型
        if (family.startsWith("i3") || family.startsWith("i4")
                || family.startsWith("d3") || family.startsWith("d4")) {
            return "local";
        }
        char first = family.charAt(0);
        if (first == 'r' || first == 'x' || first == 'i' || first == 'd') {
            return "memory";
        }
        if (first == 'c') {
            return "compute";
        }
        return "general";
    }

    public static String normalizeArch(List<String> architectures, String instanceTypeOrName) {
        if (architectures != null && !architectures.isEmpty()) {
            boolean hasX86 = false;
            boolean hasArm = false;
            for (String a : architectures) {
                if (isBlank(a)) {
                    continue;
                }
                String lower = a.trim().toLowerCase(Locale.ROOT);
                if (lower.contains("x86") || lower.contains("amd64")) {
                    hasX86 = true;
                } else if (lower.contains("arm") || lower.contains("aarch")) {
                    hasArm = true;
                }
            }
            if (hasX86) {
                return "x86_64";
            }
            if (hasArm) {
                return "arm64";
            }
        }
        if (!isBlank(instanceTypeOrName)) {
            String lower = instanceTypeOrName.trim().toLowerCase(Locale.ROOT);
            // AWS Graviton 实例族以 g 结尾（如 m6g, r6g, c7g, t4g, r7gd, c6gn）或镜像名含 arm64
            if (lower.contains("arm64") || lower.contains("aarch64")
                    || lower.matches("^[a-z]+\\d+g[a-z]*\\..*$")) {
                return "arm64";
            }
        }
        return "x86_64";
    }

    public static String normalizeOsType(String name, String description, String platformDetails) {
        String combined = (safe(name) + " " + safe(description) + " " + safe(platformDetails)).toLowerCase(Locale.ROOT);
        if (combined.contains("ubuntu")) {
            return "ubuntu";
        }
        if (combined.contains("centos")) {
            return "centos";
        }
        if (combined.contains("al2023") || combined.contains("amzn2") || combined.contains("amazon linux")) {
            return "alinux";
        }
        if (combined.contains("rocky")) {
            return "rocky";
        }
        if (combined.contains("debian")) {
            return "debian";
        }
        if (combined.contains("windows")) {
            return "windows";
        }
        return "linux";
    }

    public static CallerIdentity toCallerIdentity(GetCallerIdentityResponse resp) {
        if (resp == null) {
            return new CallerIdentity(null, null, null);
        }
        return new CallerIdentity(resp.account(), resp.userId(), resp.arn());
    }

    public static Region toRegion(software.amazon.awssdk.services.ec2.model.Region src) {
        if (src == null) {
            return null;
        }
        return new Region(src.regionName(), src.regionName());
    }

    public static Zone toZone(String regionId, AvailabilityZone src) {
        if (src == null) {
            return null;
        }
        return new Zone(src.zoneName(), src.zoneName(), regionId);
    }

    public static InstanceSpec toInstanceSpec(InstanceTypeInfo src, boolean availableInZone) {
        if (src == null) {
            return null;
        }
        InstanceSpec spec = new InstanceSpec();
        String type = src.instanceTypeAsString();
        spec.setInstanceType(type);
        int cpu = (src.vCpuInfo() != null && src.vCpuInfo().defaultVCpus() != null)
                ? src.vCpuInfo().defaultVCpus() : 0;
        int memMb = (src.memoryInfo() != null && src.memoryInfo().sizeInMiB() != null)
                ? src.memoryInfo().sizeInMiB().intValue() : 0;
        spec.setCpu(cpu);
        spec.setMemoryMb(memMb);
        spec.setMemoryGb(memMb <= 0 ? 0 : (int) Math.ceil(memMb / 1024.0d));
        List<String> archs = src.processorInfo() == null ? null : src.processorInfo().supportedArchitecturesAsStrings();
        spec.setArch(normalizeArch(archs, type));
        String family = extractShortFamily(type);
        spec.setFamily(family);
        spec.setCategory(classifyCategory(family));
        spec.setAvailableInZone(availableInZone);
        return spec;
    }

    public static Image toImage(software.amazon.awssdk.services.ec2.model.Image src) {
        if (src == null) {
            return null;
        }
        String name = !isBlank(src.name()) ? src.name() : src.imageId();
        String osType = normalizeOsType(src.name(), src.description(), src.platformDetails());
        String osVersion = !isBlank(src.description()) ? src.description() : name;
        String arch = normalizeArch(
                src.architectureAsString() == null ? null : java.util.Collections.singletonList(src.architectureAsString()),
                name);
        return new Image(src.imageId(), name, osType, osVersion, arch, src.rootDeviceName());
    }

    public static Vpc toVpc(software.amazon.awssdk.services.ec2.model.Vpc src) {
        if (src == null) {
            return null;
        }
        String name = tagValue(src.tags(), "Name");
        return new Vpc(
                src.vpcId(),
                isBlank(name) ? src.vpcId() : name,
                src.cidrBlock(),
                Boolean.TRUE.equals(src.isDefault()),
                src.stateAsString());
    }

    public static Subnet toSubnet(software.amazon.awssdk.services.ec2.model.Subnet src) {
        if (src == null) {
            return null;
        }
        String name = tagValue(src.tags(), "Name");
        int avail = src.availableIpAddressCount() == null ? 0 : src.availableIpAddressCount();
        return new Subnet(
                src.subnetId(),
                src.vpcId(),
                src.availabilityZone(),
                isBlank(name) ? src.subnetId() : name,
                src.cidrBlock(),
                avail);
    }

    public static VmInstance toVmInstance(Instance src, OperationAction action) {
        if (src == null) {
            return null;
        }
        VmInstance vm = new VmInstance();
        vm.setInstanceId(src.instanceId());
        vm.setInstanceType(src.instanceTypeAsString());
        vm.setImageId(src.imageId());
        vm.setVpcId(src.vpcId());
        vm.setSubnetId(src.subnetId());
        if (src.placement() != null) {
            vm.setZoneId(src.placement().availabilityZone());
        }
        vm.setPrivateIp(src.privateIpAddress());
        vm.setPublicIp(src.publicIpAddress());
        String stateName = src.state() == null ? null : src.state().nameAsString();
        vm.setStatus(toVmStatus(stateName, action));
        if (src.cpuOptions() != null
                && src.cpuOptions().coreCount() != null
                && src.cpuOptions().threadsPerCore() != null) {
            vm.setCpu(src.cpuOptions().coreCount() * src.cpuOptions().threadsPerCore());
        }
        vm.setChargeType("PostPaid");
        vm.setOsType(normalizeOsType(null, null, src.platformDetails()));

        Map<String, String> tags = new LinkedHashMap<String, String>();
        if (src.tags() != null) {
            for (Tag t : src.tags()) {
                if (t != null && !isBlank(t.key())) {
                    tags.put(t.key(), t.value());
                }
            }
        }
        vm.setTags(tags);
        String name = tags.get("Name");
        vm.setName(isBlank(name) ? src.instanceId() : name);
        if (!isBlank(tags.get("cpa:role"))) {
            vm.setPlacementRole(tags.get("cpa:role").trim().toUpperCase(Locale.ROOT));
        }
        return vm;
    }

    private static String tagValue(List<Tag> tags, String key) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        for (Tag t : tags) {
            if (t != null && key.equals(t.key())) {
                return t.value();
            }
        }
        return null;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
