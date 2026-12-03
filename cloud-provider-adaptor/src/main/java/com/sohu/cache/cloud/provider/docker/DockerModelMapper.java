package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Docker 容器与配置字符串到归一化模型的纯映射工具
 */
public final class DockerModelMapper {

    public static final String LABEL_MANAGED = "cpa.managed";
    public static final String LABEL_VM_ID = "cpa.vmId";
    public static final String LABEL_OPERATION = "cpa.operation";
    public static final String LABEL_ZONE = "cpa.zone";
    public static final String LABEL_ROLE = "cpa.role";
    public static final String LABEL_AFFINITY_GROUP = "cpa.affinityGroup";
    public static final String LABEL_SUBNET_ID = "cpa.subnetId";
    public static final String LABEL_INSTANCE_TYPE = "cpa.instanceType";
    public static final String LABEL_OS_TYPE = "cpa.osType";
    public static final String LABEL_DISK_GB = "cpa.diskGb";

    /** 内部标签前缀：不暴露给用户的实例 tag */
    private static final String INTERNAL_LABEL_PREFIX = "cpa.";

    private static final Pattern SPEC_PATTERN = Pattern.compile("^([^(\\s]+)\\((\\d+),(\\d+),([^)\\s]+)\\)$");
    private static final Pattern IMAGE_PATTERN = Pattern.compile("^([^(\\s]+)\\(([^)\\s]+)\\)$");

    private DockerModelMapper() {
    }

    public static VmStatus toVmStatus(String stateStatus) {
        if (stateStatus == null) {
            return VmStatus.UNKNOWN;
        }
        String normalized = stateStatus.trim().toLowerCase(Locale.ROOT);
        switch (normalized) {
            case "created":
                return VmStatus.PENDING;
            case "running":
                return VmStatus.RUNNING;
            case "paused":
            case "exited":
            case "dead":
                return VmStatus.STOPPED;
            case "restarting":
                return VmStatus.REBOOTING;
            case "removing":
                return VmStatus.TERMINATING;
            default:
                return VmStatus.UNKNOWN;
        }
    }

    public static VmInstance toVmInstance(DockerInspectInfo info, int defaultDiskGb) {
        if (info == null) {
            return null;
        }
        Map<String, String> labels = info.getLabels() == null
                ? new LinkedHashMap<String, String>()
                : new LinkedHashMap<String, String>(info.getLabels());
        String zoneId = labels.getOrDefault(LABEL_ZONE, "devnet-1");
        String subnetId = labels.getOrDefault(LABEL_SUBNET_ID, "subnet-" + zoneId);

        VmInstance vm = new VmInstance();
        vm.setInstanceId(info.getId());
        vm.setName(info.getName());
        vm.setInstanceType(labels.get(LABEL_INSTANCE_TYPE));
        vm.setImageId(info.getImage());
        vm.setVpcId("vpc-local");
        vm.setSubnetId(subnetId);
        vm.setZoneId(zoneId);
        vm.setPrivateIp(info.getIpAddress());
        vm.setStatus(toVmStatus(info.getStateStatus()));
        if (info.getNanoCpus() > 0) {
            vm.setCpu((int) Math.max(1L, Math.round(info.getNanoCpus() / 1_000_000_000.0)));
        }
        if (info.getMemoryBytes() > 0) {
            vm.setMemoryGb((int) Math.max(1L, Math.ceil(info.getMemoryBytes() / (1024.0 * 1024.0 * 1024.0))));
        }
        vm.setDiskGb(resolveDiskGb(labels, defaultDiskGb));
        vm.setOsType(labels.getOrDefault(LABEL_OS_TYPE, "ubuntu"));
        vm.setChargeType("PostPaid");
        vm.setPlacementRole(labels.getOrDefault(LABEL_ROLE, "ANY"));
        vm.setTags(userVisibleTags(labels));
        return vm;
    }

    /**
     * 内部 cpa.* 标签不下发给用户，避免与用户 tag 冲突并泄漏内部标识
     */
    public static Map<String, String> userVisibleTags(Map<String, String> labels) {
        Map<String, String> tags = new LinkedHashMap<String, String>();
        if (labels == null) {
            return tags;
        }
        for (Map.Entry<String, String> entry : labels.entrySet()) {
            if (entry.getKey() == null || entry.getKey().startsWith(INTERNAL_LABEL_PREFIX)) {
                continue;
            }
            tags.put(entry.getKey(), entry.getValue());
        }
        return tags;
    }

    /**
     * 磁盘容量优先取启动请求记录的 cpa.diskGb，其次才是配置里的默认值
     */
    private static int resolveDiskGb(Map<String, String> labels, int defaultDiskGb) {
        String raw = labels.get(LABEL_DISK_GB);
        if (raw == null || raw.trim().isEmpty()) {
            return defaultDiskGb;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            return value > 0 ? value : defaultDiskGb;
        } catch (NumberFormatException ex) {
            return defaultDiskGb;
        }
    }

    /**
     * 解析配置串: name(cpu,memoryMb,arch),...
     */
    public static List<InstanceSpec> parseSpecs(String configStr) {
        List<InstanceSpec> specs = new ArrayList<InstanceSpec>();
        if (configStr == null || configStr.trim().isEmpty()) {
            return specs;
        }
        // 按 "), " 或 ")," 分割，避免拆分括号内的逗号
        String[] items = configStr.trim().split("\\)\\s*,\\s*");
        for (int i = 0; i < items.length; i++) {
            String token = items[i].trim();
            if (token.isEmpty()) {
                continue;
            }
            if (!token.endsWith(")")) {
                token = token + ")";
            }
            Matcher m = SPEC_PATTERN.matcher(token);
            if (!m.matches()) {
                continue;
            }
            String name = m.group(1);
            int cpu = Integer.parseInt(m.group(2));
            int memMb = Integer.parseInt(m.group(3));
            String arch = m.group(4);

            InstanceSpec spec = new InstanceSpec();
            spec.setInstanceType(name);
            spec.setCpu(cpu);
            spec.setMemoryMb(memMb);
            spec.setMemoryGb((int) Math.ceil(memMb / 1024.0));
            spec.setArch(arch);
            spec.setFamily("dev");
            spec.setCategory("local");
            spec.setAvailableInZone(true);
            specs.add(spec);
        }
        return specs;
    }

    /**
     * 解析镜像配置串: image:tag(osType),...
     */
    public static List<Image> parseImages(String configStr) {
        List<Image> images = new ArrayList<Image>();
        if (configStr == null || configStr.trim().isEmpty()) {
            return images;
        }
        String[] items = configStr.trim().split("\\s*,\\s*");
        for (String item : items) {
            if (item.isEmpty()) {
                continue;
            }
            Matcher m = IMAGE_PATTERN.matcher(item);
            if (m.matches()) {
                String imageId = m.group(1);
                String osType = m.group(2);
                String version = imageId.contains(":") ? imageId.substring(imageId.indexOf(':') + 1) : "latest";
                images.add(new Image(imageId, imageId, osType, version, "x86_64"));
            } else {
                images.add(new Image(item, item, "ubuntu", "latest", "x86_64"));
            }
        }
        return images;
    }
}
