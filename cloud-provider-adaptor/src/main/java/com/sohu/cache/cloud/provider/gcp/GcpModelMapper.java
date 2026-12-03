package com.sohu.cache.cloud.provider.gcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.provider.model.Zone;
import com.sohu.cache.cloud.security.HmacSigner;

import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * GCP Compute Engine v1 REST JSON 到归一化模型的无状态转换器（§3.9b, §3.10）：
 * 关键状态约定：GCE 的 TERMINATED / SUSPENDED 表示已关机（映射到 VmStatus.STOPPED）；
 * 被销毁的实例会返回 404 或从 aggregated/instances 消失，由 OperationPoller 识别为 TERMINATED。
 */
public final class GcpModelMapper {

    private GcpModelMapper() {
    }

    public static VmStatus toVmStatus(String gceStatus, OperationAction action) {
        if (isBlank(gceStatus)) {
            return VmStatus.UNKNOWN;
        }
        String s = gceStatus.trim().toUpperCase(Locale.ROOT);
        if ("PROVISIONING".equals(s) || "STAGING".equals(s)) {
            return action == OperationAction.START_VM ? VmStatus.STARTING : VmStatus.PENDING;
        }
        if ("RUNNING".equals(s)) {
            return VmStatus.RUNNING;
        }
        if ("STOPPING".equals(s) || "SUSPENDING".equals(s)) {
            return action == OperationAction.DELETE_VM ? VmStatus.TERMINATING : VmStatus.STOPPING;
        }
        if ("TERMINATED".equals(s) || "SUSPENDED".equals(s)) {
            return VmStatus.STOPPED;
        }
        return VmStatus.UNKNOWN;
    }

    public static Region toRegion(JsonNode node) {
        if (node == null || isBlank(text(node, "name"))) {
            return null;
        }
        String name = text(node, "name");
        return new Region(name, name);
    }

    public static Zone toZone(String fallbackRegionId, JsonNode node) {
        if (node == null || isBlank(text(node, "name"))) {
            return null;
        }
        String zoneName = text(node, "name");
        String regionId = lastSegment(text(node, "region"));
        if (isBlank(regionId)) {
            regionId = !isBlank(fallbackRegionId) ? fallbackRegionId : regionFromZone(zoneName);
        }
        return new Zone(zoneName, zoneName, regionId);
    }

    public static InstanceSpec toInstanceSpec(JsonNode node, boolean availableInZone) {
        if (node == null || isBlank(text(node, "name"))) {
            return null;
        }
        String type = text(node, "name");
        int cpu = node.path("guestCpus").asInt(0);
        int memMb = node.path("memoryMb").asInt(0);
        int memGb = memMb <= 0 ? 0 : (int) Math.ceil(memMb / 1024.0);
        String arch = inferArch(type);
        String family = extractFamily(type);
        String category = inferCategory(type, family);

        InstanceSpec spec = new InstanceSpec();
        spec.setInstanceType(type);
        spec.setCpu(cpu);
        spec.setMemoryMb(memMb);
        spec.setMemoryGb(memGb);
        spec.setArch(arch);
        spec.setFamily(family);
        spec.setCategory(category);
        spec.setAvailableInZone(availableInZone);
        return spec;
    }

    public static Image toImage(String imageProject, JsonNode node) {
        if (node == null || isBlank(text(node, "name"))) {
            return null;
        }
        // 跳过已弃用镜像
        JsonNode dep = node.get("deprecated");
        if (dep != null && dep.isObject() && !isBlank(text(dep, "state"))) {
            return null;
        }
        String name = text(node, "name");
        String imageId = isBlank(imageProject)
                ? name
                : ("projects/" + imageProject.trim() + "/global/images/" + name);
        String family = text(node, "family");
        String osType = inferOsType(name, family, imageProject);
        String osVersion = !isBlank(family) ? family : name;
        String rawArch = text(node, "architecture");
        String arch = (rawArch != null && rawArch.toUpperCase(Locale.ROOT).contains("ARM")) ? "arm64" : "x86_64";
        return new Image(imageId, name, osType, osVersion, arch);
    }

    public static Vpc toVpc(JsonNode node) {
        if (node == null || isBlank(text(node, "name"))) {
            return null;
        }
        String name = text(node, "name");
        return new Vpc(name, name, "", "default".equals(name), "Available");
    }

    public static Subnet toSubnet(JsonNode node) {
        if (node == null || isBlank(text(node, "name"))) {
            return null;
        }
        String name = text(node, "name");
        String vpcId = lastSegment(text(node, "network"));
        String cidr = text(node, "ipCidrRange");
        Integer usableIps = estimateUsableIps(cidr);
        // GCP 子网为区域级（覆盖该区域全部可用区），zoneId 为 null
        return new Subnet(name, vpcId, null, name, cidr, usableIps);
    }

    public static VmInstance toVmInstance(JsonNode node, OperationAction action) {
        if (node == null || isBlank(text(node, "name"))) {
            return null;
        }
        String name = text(node, "name");
        String zoneId = lastSegment(text(node, "zone"));
        String canonicalId = isBlank(zoneId) ? name : (zoneId + "/" + name);

        VmInstance vm = new VmInstance();
        vm.setInstanceId(canonicalId);
        vm.setName(name);
        vm.setZoneId(zoneId);
        vm.setInstanceType(lastSegment(text(node, "machineType")));
        vm.setStatus(toVmStatus(text(node, "status"), action));

        JsonNode nics = node.get("networkInterfaces");
        if (nics != null && nics.isArray() && nics.size() > 0) {
            JsonNode nic0 = nics.get(0);
            vm.setVpcId(lastSegment(text(nic0, "network")));
            vm.setSubnetId(lastSegment(text(nic0, "subnetwork")));
            vm.setPrivateIp(text(nic0, "networkIP"));
            JsonNode accessConfigs = nic0.get("accessConfigs");
            if (accessConfigs != null && accessConfigs.isArray() && accessConfigs.size() > 0) {
                vm.setPublicIp(text(accessConfigs.get(0), "natIP"));
            }
        }

        JsonNode disks = node.get("disks");
        if (disks != null && disks.isArray()) {
            int totalDiskGb = 0;
            for (JsonNode d : disks) {
                totalDiskGb += d.path("diskSizeGb").asInt(0);
            }
            if (totalDiskGb > 0) {
                vm.setDiskGb(totalDiskGb);
            }
        }

        Map<String, String> tags = new LinkedHashMap<String, String>();
        JsonNode labels = node.get("labels");
        if (labels != null && labels.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = labels.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String val = e.getValue() == null ? "" : e.getValue().asText("");
                tags.put(e.getKey(), val);
                if (("cpa-role".equalsIgnoreCase(e.getKey()) || "cpa_role".equalsIgnoreCase(e.getKey()))
                        && !isBlank(val)) {
                    vm.setPlacementRole(val.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        vm.setTags(tags);
        return vm;
    }

    public static String inferArch(String machineType) {
        if (isBlank(machineType)) {
            return "x86_64";
        }
        String lower = machineType.trim().toLowerCase(Locale.ROOT);
        if (lower.startsWith("t2a-") || lower.startsWith("c4a-")) {
            return "arm64";
        }
        return "x86_64";
    }

    public static String extractFamily(String machineType) {
        if (isBlank(machineType)) {
            return "";
        }
        String trimmed = machineType.trim().toLowerCase(Locale.ROOT);
        int lastDash = trimmed.lastIndexOf('-');
        if (lastDash > 0) {
            String tail = trimmed.substring(lastDash + 1);
            if (tail.matches("\\d+")) {
                return trimmed.substring(0, lastDash);
            }
        }
        return trimmed;
    }

    public static String inferCategory(String machineType, String family) {
        String s = (machineType == null ? "" : machineType.toLowerCase(Locale.ROOT));
        // m1 同时存在通用型（m1-standard-*）与内存型（m1-ultramem-*），因此不能按 m1- 前缀整体判为 memory
        if (s.contains("highmem") || s.contains("ultramem") || s.contains("megamem")
                || s.startsWith("m2-") || s.startsWith("m3-") || s.startsWith("x4-")) {
            return "memory";
        }
        if (s.contains("highcpu") || s.startsWith("c2-") || s.startsWith("c2d-")
                || s.startsWith("c3-") || s.startsWith("c3d-") || s.startsWith("c4-") || s.startsWith("c4a-")) {
            return "compute";
        }
        return "general";
    }

    public static String inferOsType(String imageName, String family, String imageProject) {
        String combined = ((imageName == null ? "" : imageName) + " "
                + (family == null ? "" : family) + " "
                + (imageProject == null ? "" : imageProject)).toLowerCase(Locale.ROOT);
        if (combined.contains("ubuntu")) {
            return "ubuntu";
        }
        if (combined.contains("debian")) {
            return "debian";
        }
        if (combined.contains("rocky")) {
            return "rocky";
        }
        if (combined.contains("centos")) {
            return "centos";
        }
        if (combined.contains("rhel")) {
            return "rhel";
        }
        return "linux";
    }

    /**
     * 将任意资源名清洗为合法的 GCP RFC1035 名称（小写字母开头，仅含 [a-z0-9-]，长度 1..63）
     */
    public static String sanitizeRfc1035Name(String raw, String fallback) {
        String base = isBlank(raw) ? fallback : raw.trim().toLowerCase(Locale.ROOT);
        String cleaned = base.replaceAll("[^a-z0-9-]+", "-").replaceAll("^-+", "").replaceAll("-+$", "");
        if (cleaned.isEmpty()) {
            cleaned = fallback;
        }
        if (!Character.isLetter(cleaned.charAt(0))) {
            cleaned = "g-" + cleaned;
        }
        if (cleaned.length() > 63) {
            cleaned = cleaned.substring(0, 63).replaceAll("-+$", "");
        }
        return cleaned;
    }

    /**
     * 将标签键/值清洗为合法的 GCP Label（仅含 [a-z0-9_-]，长度 ≤ 63）
     */
    public static String normalizeLabelKey(String key) {
        if (isBlank(key)) {
            return null;
        }
        String cleaned = key.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-");
        if (cleaned.isEmpty()) {
            return null;
        }
        if (!Character.isLetter(cleaned.charAt(0))) {
            cleaned = "k-" + cleaned;
        }
        return cleaned.length() > 63 ? cleaned.substring(0, 63) : cleaned;
    }

    public static String normalizeLabelValue(String value) {
        if (value == null) {
            return "";
        }
        String cleaned = value.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-");
        if (cleaned.isEmpty()) {
            return "";
        }
        // GCP label 值同样必须以小写字母开头（[a-z][a-z0-9_-]{0,62}），数字开头的值会被 API 拒绝
        if (!Character.isLetter(cleaned.charAt(0))) {
            cleaned = "v-" + cleaned;
        }
        return cleaned.length() > 63 ? cleaned.substring(0, 63) : cleaned;
    }

    /**
     * 生成 GCP 防火墙规则名：区分后缀（ssh/redis/intra）放在末尾且永不截断，
     * 安全组名超长时用其哈希区分，避免截断后三条规则互相覆盖。
     */
    public static String buildFirewallRuleName(String sgTag, String vpcHash, String purpose) {
        String tag = isBlank(sgTag) ? "cachecloud-redis-sg" : sgTag.trim().toLowerCase(Locale.ROOT);
        String tagHash = HmacSigner.sha256Hex(tag.getBytes(StandardCharsets.UTF_8)).substring(0, 8);
        String head = tag.length() > 34 ? tag.substring(0, 34) : tag;
        return sanitizeRfc1035Name(head + "-" + vpcHash + "-" + tagHash + "-" + purpose, "cpa-fw");
    }

    public static String lastSegment(String selfLinkOrName) {
        if (isBlank(selfLinkOrName)) {
            return null;
        }
        String s = selfLinkOrName.trim();
        while (s.endsWith("/") && s.length() > 1) {
            s = s.substring(0, s.length() - 1);
        }
        int slash = s.lastIndexOf('/');
        return slash >= 0 ? s.substring(slash + 1) : s;
    }

    public static String regionFromZone(String zoneId) {
        if (isBlank(zoneId)) {
            return null;
        }
        int lastDash = zoneId.lastIndexOf('-');
        return lastDash > 0 ? zoneId.substring(0, lastDash) : zoneId;
    }

    private static Integer estimateUsableIps(String cidr) {
        if (isBlank(cidr) || !cidr.contains("/")) {
            return null;
        }
        try {
            int prefix = Integer.parseInt(cidr.substring(cidr.indexOf('/') + 1).trim());
            if (prefix < 0 || prefix > 32) {
                return null;
            }
            long total = 1L << (32 - prefix);
            // GCP 每子网保留 4 个地址（网络、网关、倒数第二、广播）
            long usable = Math.max(0L, total - 4L);
            return usable > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) usable;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String v = node.get(field).asText(null);
        return isBlank(v) ? null : v.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
