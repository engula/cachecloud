package com.sohu.cache.cloud.provider.aliyun;

import com.aliyun.ecs20140526.models.DescribeImagesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstancesResponseBody;
import com.aliyun.ecs20140526.models.DescribeRegionsResponseBody;
import com.aliyun.ecs20140526.models.DescribeZonesResponseBody;
import com.aliyun.sts20150401.models.GetCallerIdentityResponseBody;
import com.aliyun.vpc20160428.models.DescribeVSwitchesResponseBody;
import com.aliyun.vpc20160428.models.DescribeVpcsResponseBody;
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

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 阿里云 SDK 响应对象到归一化 SPI 模型的纯转换器（无副作用、无网络调用，§3.8 & §3.10）
 */
public final class AliyunModelMapper {

    private static final Set<String> THROTTLING_CODES = new HashSet<String>(Arrays.asList(
            "Throttling",
            "Throttling.User",
            "Throttling.API",
            "Throttling.System",
            "RequestLimitExceeded",
            "FlowControl",
            "ServiceUnavailable"
    ));

    private AliyunModelMapper() {
    }

    public static VmStatus toVmStatus(String ecsStatus, OperationAction action) {
        if (isBlank(ecsStatus)) {
            return VmStatus.UNKNOWN;
        }
        String normalized = ecsStatus.trim();
        if ("Pending".equalsIgnoreCase(normalized)) {
            return VmStatus.PENDING;
        }
        if ("Starting".equalsIgnoreCase(normalized)) {
            return VmStatus.STARTING;
        }
        if ("Running".equalsIgnoreCase(normalized)) {
            return VmStatus.RUNNING;
        }
        if ("Stopping".equalsIgnoreCase(normalized)) {
            return action == OperationAction.DELETE_VM ? VmStatus.TERMINATING : VmStatus.STOPPING;
        }
        if ("Stopped".equalsIgnoreCase(normalized)) {
            return VmStatus.STOPPED;
        }
        return VmStatus.UNKNOWN;
    }

    public static int ceilMbToGb(Integer memoryMb) {
        if (memoryMb == null || memoryMb <= 0) {
            return 0;
        }
        return (int) Math.ceil(memoryMb / 1024.0d);
    }

    public static String normalizeArch(String rawArch, String instanceTypeOrName) {
        if (!isBlank(rawArch)) {
            String lower = rawArch.trim().toLowerCase(Locale.ROOT);
            if (lower.contains("arm") || lower.contains("aarch")) {
                return "arm64";
            }
            if (lower.contains("x86") || lower.contains("amd64") || lower.contains("i386") || lower.contains("intel")) {
                return "x86_64";
            }
        }
        if (!isBlank(instanceTypeOrName)) {
            String lower = instanceTypeOrName.trim().toLowerCase(Locale.ROOT);
            // 阿里云倚天 ARM64 规格族通常以 y 或 6r 结尾（如 ecs.g8y / ecs.c8y / ecs.r8y / ecs.g6r / ecs.c6r）或名称含 arm64/aarch64
            if (lower.contains("arm64") || lower.contains("aarch64")
                    || lower.matches("^ecs\\.[a-z]+\\d+y\\..*$")
                    || lower.matches("^ecs\\.[a-z]+6r\\..*$")) {
                return "arm64";
            }
        }
        return "x86_64";
    }

    public static String extractShortFamily(String instanceTypeFamily, String instanceTypeId) {
        String source = !isBlank(instanceTypeFamily) ? instanceTypeFamily.trim() : "";
        if (source.isEmpty() && !isBlank(instanceTypeId)) {
            String[] parts = instanceTypeId.trim().split("\\.");
            if (parts.length >= 2) {
                source = parts[0] + "." + parts[1];
            } else {
                source = instanceTypeId.trim();
            }
        }
        if (source.startsWith("ecs.")) {
            return source.substring(4);
        }
        return source;
    }

    public static String classifyCategory(String shortFamily) {
        if (isBlank(shortFamily)) {
            return "general";
        }
        char first = Character.toLowerCase(shortFamily.trim().charAt(0));
        if (first == 'r' || first == 'i' || first == 'd') {
            return "memory";
        }
        if (first == 'c') {
            return "compute";
        }
        return "general";
    }

    public static String normalizeOsType(String platform, String osName, String osType) {
        String combined = (safe(platform) + " " + safe(osName) + " " + safe(osType)).toLowerCase(Locale.ROOT);
        if (combined.contains("ubuntu")) {
            return "ubuntu";
        }
        if (combined.contains("centos")) {
            return "centos";
        }
        if (combined.contains("aliyun") || combined.contains("alibaba cloud linux") || combined.contains("anolis")) {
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

    public static boolean isThrottlingErrorCode(String errorCode) {
        if (isBlank(errorCode)) {
            return false;
        }
        String trimmed = errorCode.trim();
        return THROTTLING_CODES.contains(trimmed) || trimmed.startsWith("Throttling");
    }

    public static CallerIdentity toCallerIdentity(GetCallerIdentityResponseBody body) {
        if (body == null) {
            return new CallerIdentity(null, null, null);
        }
        String userId = !isBlank(body.getUserId()) ? body.getUserId()
                : (!isBlank(body.getPrincipalId()) ? body.getPrincipalId() : body.getIdentityType());
        return new CallerIdentity(body.getAccountId(), userId, body.getArn());
    }

    public static Region toRegion(DescribeRegionsResponseBody.DescribeRegionsResponseBodyRegionsRegion src) {
        if (src == null) {
            return null;
        }
        String name = !isBlank(src.getLocalName()) ? src.getLocalName() : src.getRegionId();
        return new Region(src.getRegionId(), name);
    }

    public static Zone toZone(String regionId, DescribeZonesResponseBody.DescribeZonesResponseBodyZonesZone src) {
        if (src == null) {
            return null;
        }
        String name = !isBlank(src.getLocalName()) ? src.getLocalName() : src.getZoneId();
        return new Zone(src.getZoneId(), name, regionId);
    }

    public static InstanceSpec toInstanceSpec(
            DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType src,
            boolean availableInZone) {
        if (src == null) {
            return null;
        }
        InstanceSpec spec = new InstanceSpec();
        spec.setInstanceType(src.getInstanceTypeId());
        spec.setCpu(src.getCpuCoreCount() == null ? 0 : src.getCpuCoreCount());
        int memMb = src.getMemorySize() == null ? 0 : Math.round(src.getMemorySize() * 1024.0f);
        spec.setMemoryMb(memMb);
        spec.setMemoryGb(ceilMbToGb(memMb));
        spec.setArch(normalizeArch(src.getCpuArchitecture(), src.getInstanceTypeId()));
        String shortFamily = extractShortFamily(src.getInstanceTypeFamily(), src.getInstanceTypeId());
        spec.setFamily(shortFamily);
        spec.setCategory(classifyCategory(shortFamily));
        spec.setAvailableInZone(availableInZone);
        return spec;
    }

    public static Image toImage(DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage src) {
        if (src == null) {
            return null;
        }
        String name = !isBlank(src.getImageName()) ? src.getImageName() : src.getImageId();
        String osType = normalizeOsType(src.getPlatform(), src.getOSName(), src.getOSType());
        String osVersion = !isBlank(src.getOSNameEn()) ? src.getOSNameEn() : src.getOSName();
        String arch = normalizeArch(src.getArchitecture(), name);
        return new Image(src.getImageId(), name, osType, osVersion, arch);
    }

    public static Vpc toVpc(DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcsVpc src) {
        if (src == null) {
            return null;
        }
        // 无名 VPC 回退到 vpcId（与 AWS / GCP 映射器保持一致），避免 name 为空写入 cloud_vpc.name
        String name = !isBlank(src.getVpcName()) ? src.getVpcName() : src.getVpcId();
        return new Vpc(
                src.getVpcId(),
                name,
                src.getCidrBlock(),
                Boolean.TRUE.equals(src.getIsDefault()),
                src.getStatus());
    }

    public static Subnet toSubnet(DescribeVSwitchesResponseBody.DescribeVSwitchesResponseBodyVSwitchesVSwitch src) {
        if (src == null) {
            return null;
        }
        int avail = src.getAvailableIpAddressCount() == null
                ? 0
                : (int) Math.min(Integer.MAX_VALUE, Math.max(0L, src.getAvailableIpAddressCount()));
        return new Subnet(
                src.getVSwitchId(),
                src.getVpcId(),
                src.getZoneId(),
                src.getVSwitchName(),
                src.getCidrBlock(),
                avail);
    }

    public static VmInstance toVmInstance(
            DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance src,
            OperationAction action) {
        if (src == null) {
            return null;
        }
        VmInstance vm = new VmInstance();
        vm.setInstanceId(src.getInstanceId());
        vm.setName(src.getInstanceName());
        vm.setInstanceType(src.getInstanceType());
        vm.setImageId(src.getImageId());
        vm.setZoneId(src.getZoneId());
        vm.setStatus(toVmStatus(src.getStatus(), action));
        vm.setCpu(src.getCpu());
        vm.setMemoryGb(src.getMemory() == null ? null : ceilMbToGb(src.getMemory()));
        vm.setOsType(normalizeOsType(null, src.getOSName(), src.getOSType()));
        vm.setChargeType(src.getInstanceChargeType());

        DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceVpcAttributes vpcAttrs =
                src.getVpcAttributes();
        if (vpcAttrs != null) {
            vm.setVpcId(vpcAttrs.getVpcId());
            vm.setSubnetId(vpcAttrs.getVSwitchId());
            if (vpcAttrs.getPrivateIpAddress() != null
                    && vpcAttrs.getPrivateIpAddress().getIpAddress() != null
                    && !vpcAttrs.getPrivateIpAddress().getIpAddress().isEmpty()) {
                vm.setPrivateIp(vpcAttrs.getPrivateIpAddress().getIpAddress().get(0));
            }
        }

        if (src.getEipAddress() != null && !isBlank(src.getEipAddress().getIpAddress())) {
            vm.setPublicIp(src.getEipAddress().getIpAddress());
        } else if (src.getPublicIpAddress() != null
                && src.getPublicIpAddress().getIpAddress() != null
                && !src.getPublicIpAddress().getIpAddress().isEmpty()) {
            vm.setPublicIp(src.getPublicIpAddress().getIpAddress().get(0));
        }

        Map<String, String> tags = new LinkedHashMap<String, String>();
        if (src.getTags() != null && src.getTags().getTag() != null) {
            List<DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTagsTag> tagList =
                    src.getTags().getTag();
            for (DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstanceTagsTag t : tagList) {
                if (t != null && !isBlank(t.getTagKey())) {
                    tags.put(t.getTagKey(), t.getTagValue());
                }
            }
        }
        vm.setTags(tags);
        if (tags.containsKey("cpa:role") && !isBlank(tags.get("cpa:role"))) {
            vm.setPlacementRole(tags.get("cpa:role").trim().toUpperCase(Locale.ROOT));
        }
        return vm;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
