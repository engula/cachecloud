package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.SaveLaunchSettingRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 纯逻辑启动请求与运行期默认启动配置校验器（§3.7）：
 * 一次收集全部问题并以中文列表返回，避免逐条暴露错误。
 */
@Component
public class LaunchRequestValidator {

    private static final Set<String> VALID_ROLES = new HashSet<String>(
            Arrays.asList("PRIMARY", "REPLICA", "SENTINEL", "ANY"));
    private static final Set<String> VALID_AFFINITY_MODES = new HashSet<String>(
            Arrays.asList("STRICT_ROLE_ZONE", "ANTI_AFFINITY", "ANY"));
    private static final Set<String> VALID_LAUNCH_SCOPES = new HashSet<String>(
            Arrays.asList("DEFAULT", "DATA", "SENTINEL", "PRIMARY", "REPLICA"));
    private static final Pattern NAME_PREFIX_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$");

    public List<String> validate(CreateVmRequest req,
                                 List<ZonePlanner.VmPlacementSlot> slots,
                                 Map<String, List<InstanceSpec>> catalogByZone,
                                 List<Image> images,
                                 Map<String, Subnet> subnetsById,
                                 Set<String> validZones,
                                 VmRules rules) {
        List<String> problems = new ArrayList<String>();
        if (req == null) {
            problems.add("创建请求不能为空");
            return problems;
        }

        int count = req.getCount() == null ? 1 : req.getCount();
        if (count < 1 || count > 10) {
            problems.add("count 必须在 1 到 10 之间");
        }
        if (!isBlank(req.getChargeType()) && !"PostPaid".equals(req.getChargeType().trim())) {
            problems.add("当前仅支持按量付费(PostPaid)，不支持计费方式: " + req.getChargeType());
        }
        if (!isBlank(req.getPlacementRole()) && !VALID_ROLES.contains(req.getPlacementRole().trim().toUpperCase())) {
            problems.add("不支持的 placementRole: " + req.getPlacementRole() + "（仅允许 PRIMARY/REPLICA/SENTINEL/ANY）");
        }
        if (!isBlank(req.getNamePrefix()) && !NAME_PREFIX_PATTERN.matcher(req.getNamePrefix().trim()).matches()) {
            problems.add("namePrefix 格式无效（仅允许字母数字开头，可含 . _ -，长度 ≤ 64）: " + req.getNamePrefix());
        }

        validateDiskBounds(req.getSystemDiskGb(), req.getDataDiskGb(), rules, problems);

        // 校验 ZonePlan 反亲和与字段成对完整性
        if (req.getZonePlan() != null) {
            validateZonePlan(req.getZonePlan(), validZones, subnetsById, req.getVpcId(), problems);
        }

        // 校验每个规划槽位的子网归属与可用区匹配
        Set<String> plannedZones = new LinkedHashSet<String>();
        if (slots == null || slots.isEmpty()) {
            problems.add("未规划出任何可用区/子网槽位，请指定 (zoneId, subnetId)、zoneSubnets 或 zonePlan");
        } else {
            for (ZonePlanner.VmPlacementSlot slot : slots) {
                if (isBlank(slot.getSubnetId())) {
                    problems.add("槽位 #" + slot.getSlotIndex() + " 缺少 subnetId");
                    continue;
                }
                Subnet sub = resolveSubnet(subnetsById, slot.getSubnetId());
                if (sub == null) {
                    problems.add("子网 " + slot.getSubnetId() + " 不属于 VPC " + req.getVpcId() + " 或不存在");
                    continue;
                }
                if (!isBlank(req.getVpcId()) && !isBlank(sub.getVpcId()) && !req.getVpcId().trim().equals(sub.getVpcId())) {
                    problems.add("子网 " + sub.getSubnetId() + " 属于 VPC " + sub.getVpcId() + "，与目标 VPC " + req.getVpcId() + " 不一致");
                }
                String effectiveZone = isBlank(slot.getZoneId()) ? sub.getZoneId() : slot.getZoneId();
                if (isBlank(effectiveZone)) {
                    problems.add("槽位 #" + slot.getSlotIndex() + " 缺少可用区 zoneId（区域级子网需显式指定可用区）");
                }
                if (!isBlank(slot.getZoneId()) && !isBlank(sub.getZoneId()) && !slot.getZoneId().equals(sub.getZoneId())) {
                    problems.add("槽位 #" + slot.getSlotIndex() + " 子网 " + sub.getSubnetId()
                            + " 所在可用区(" + sub.getZoneId() + ")与指定可用区(" + slot.getZoneId() + ")不一致");
                }
                if (validZones != null && !validZones.isEmpty() && !isBlank(effectiveZone) && !validZones.contains(effectiveZone)) {
                    problems.add("可用区 " + effectiveZone + " 不在区域 " + req.getRegionId() + " 中");
                }
                if (!isBlank(effectiveZone)) {
                    plannedZones.add(effectiveZone);
                }
            }
        }

        // 校验实例规格在每个规划可用区中均存在且合规
        String requestedType = trimToNull(req.getInstanceType());
        InstanceSpec firstMatchedSpec = null;
        if (requestedType != null) {
            if (plannedZones.isEmpty() && catalogByZone != null && !catalogByZone.isEmpty()) {
                plannedZones.addAll(catalogByZone.keySet());
            }
            for (String zone : plannedZones) {
                List<InstanceSpec> catalog = catalogByZone == null ? null : catalogByZone.get(zone);
                if (catalog == null && catalogByZone != null) {
                    catalog = catalogByZone.get("");
                }
                InstanceSpec spec = findSpec(catalog, requestedType);
                if (spec == null) {
                    problems.add("可用区 " + zone + " 不支持实例规格: " + requestedType);
                } else if (!spec.isEligible()) {
                    problems.add("可用区 " + zone + " " + InstanceSpecSelector.describeIneligible(spec, rules));
                } else if (firstMatchedSpec == null) {
                    firstMatchedSpec = spec;
                }
            }
        }

        // 校验镜像（支持按 imageId 或 imageName 匹配）及架构一致性
        if (isBlank(req.getImageId())) {
            problems.add("imageId 不能为空");
        } else if (images != null && !images.isEmpty()) {
            Image matchedImage = findImage(images, req.getImageId().trim());
            if (matchedImage == null) {
                problems.add("未找到镜像: " + req.getImageId());
            } else if (firstMatchedSpec != null
                    && !isBlank(matchedImage.getArch())
                    && !isBlank(firstMatchedSpec.getArch())
                    && !matchedImage.getArch().equalsIgnoreCase(firstMatchedSpec.getArch())) {
                problems.add("镜像架构(" + matchedImage.getArch() + ")与实例规格 " + firstMatchedSpec.getInstanceType()
                        + " 架构(" + firstMatchedSpec.getArch() + ")不匹配");
            }
        }

        return problems;
    }

    /**
     * 校验 PUT /v1/launch-settings 保存项（仅校验非空字段，一次返回全部问题）
     */
    public List<String> validateLaunchDefaults(SaveLaunchSettingRequest req,
                                               Map<String, List<InstanceSpec>> catalogByZone,
                                               List<Image> images,
                                               Map<String, Subnet> subnetsById,
                                               Set<String> validZones,
                                               VmRules rules) {
        return validateLaunchDefaults(req, catalogByZone, images, subnetsById, validZones, rules, null);
    }

    /**
     * 校验 PUT /v1/launch-settings 保存项；targetVpcId 非空时同时校验默认子网属于该 VPC
     */
    public List<String> validateLaunchDefaults(SaveLaunchSettingRequest req,
                                               Map<String, List<InstanceSpec>> catalogByZone,
                                               List<Image> images,
                                               Map<String, Subnet> subnetsById,
                                               Set<String> validZones,
                                               VmRules rules,
                                               String targetVpcId) {
        List<String> problems = new ArrayList<String>();
        if (req == null) {
            problems.add("启动配置请求不能为空");
            return problems;
        }
        String scope = isBlank(req.getRoleScope()) ? "DEFAULT" : req.getRoleScope().trim().toUpperCase();
        if (!VALID_LAUNCH_SCOPES.contains(scope)) {
            problems.add("roleScope 仅支持 DEFAULT / DATA / SENTINEL / PRIMARY / REPLICA");
        }
        validateDiskBounds(req.getSystemDiskGb(), req.getDataDiskGb(), rules, problems);

        if (!isBlank(req.getZoneId()) && validZones != null && !validZones.isEmpty()
                && !validZones.contains(req.getZoneId().trim())) {
            problems.add("默认可用区 " + req.getZoneId() + " 不在区域 " + req.getRegionId() + " 中");
        }
        if (!isBlank(req.getSubnetId()) && subnetsById != null && !subnetsById.isEmpty()) {
            Subnet sub = resolveSubnet(subnetsById, req.getSubnetId().trim());
            if (sub == null) {
                problems.add("默认子网 " + req.getSubnetId() + " 不存在");
            } else {
                if (!isBlank(targetVpcId) && !isBlank(sub.getVpcId())
                        && !targetVpcId.trim().equals(sub.getVpcId().trim())) {
                    problems.add("默认子网 " + sub.getSubnetId() + " 属于 VPC " + sub.getVpcId()
                            + "，与目标 VPC " + targetVpcId + " 不一致");
                }
                if (!isBlank(req.getZoneId()) && !isBlank(sub.getZoneId())
                        && !req.getZoneId().trim().equals(sub.getZoneId())) {
                    problems.add("默认子网 " + sub.getSubnetId() + " 所在可用区(" + sub.getZoneId()
                            + ")与默认可用区(" + req.getZoneId() + ")不一致");
                }
            }
        }

        if (req.getZonePlan() != null) {
            validateZonePlan(req.getZonePlan(), validZones, subnetsById, targetVpcId, problems);
        }

        InstanceSpec matchedSpec = null;
        if (!isBlank(req.getInstanceType())) {
            String targetType = req.getInstanceType().trim();
            List<InstanceSpec> catalog = resolveDefaultCatalog(catalogByZone, req.getZoneId());
            InstanceSpec spec = findSpec(catalog, targetType);
            if (spec == null) {
                problems.add("不支持的默认实例规格: " + targetType);
            } else if (!spec.isEligible()) {
                problems.add(InstanceSpecSelector.describeIneligible(spec, rules));
            } else {
                matchedSpec = spec;
            }
        }

        if (!isBlank(req.getImageId()) && images != null && !images.isEmpty()) {
            Image img = findImage(images, req.getImageId().trim());
            if (img == null) {
                problems.add("未找到默认镜像: " + req.getImageId());
            } else if (matchedSpec != null && !isBlank(img.getArch()) && !isBlank(matchedSpec.getArch())
                    && !img.getArch().equalsIgnoreCase(matchedSpec.getArch())) {
                problems.add("默认镜像架构(" + img.getArch() + ")与默认实例规格架构(" + matchedSpec.getArch() + ")不匹配");
            }
        }
        return problems;
    }

    public static Image findImage(List<Image> images, String idOrName) {
        if (images == null || isBlank(idOrName)) {
            return null;
        }
        String key = idOrName.trim();
        for (Image img : images) {
            if (img == null) {
                continue;
            }
            if (key.equals(img.getImageId()) || key.equals(img.getImageName())) {
                return img;
            }
        }
        return null;
    }

    public static Subnet resolveSubnet(Map<String, Subnet> subnetsById, String subnetId) {
        if (subnetsById == null || isBlank(subnetId)) {
            return null;
        }
        String key = subnetId.trim();
        Subnet exact = subnetsById.get(key);
        if (exact != null) {
            return exact;
        }
        // 本地 Docker 兼容别名：subnet-devnet -> subnet-devnet-1
        if ("subnet-devnet".equals(key) && subnetsById.containsKey("subnet-devnet-1")) {
            return subnetsById.get("subnet-devnet-1");
        }
        return null;
    }

    private void validateZonePlan(CreateVmRequest.ZonePlan zp,
                                  Set<String> validZones,
                                  Map<String, Subnet> subnetsById,
                                  String vpcId,
                                  List<String> problems) {
        // affinityMode 缺省为 ANTI_AFFINITY：副本必须落在与主节点不同的可用区
        String affinityMode = isBlank(zp.getAffinityMode())
                ? "ANTI_AFFINITY" : zp.getAffinityMode().trim().toUpperCase();
        if (!VALID_AFFINITY_MODES.contains(affinityMode)) {
            problems.add("不支持的 affinityMode: " + zp.getAffinityMode());
        }
        boolean anyMode = "ANY".equals(affinityMode);
        int replicasPerPrimary = zp.getReplicasPerPrimary() == null
                ? 1 : Math.max(0, zp.getReplicasPerPrimary());
        int replicaZoneCount = zp.getReplicaZoneIds() == null ? 0 : zp.getReplicaZoneIds().size();
        int replicaSubnetCount = zp.getReplicaSubnetIds() == null ? 0 : zp.getReplicaSubnetIds().size();

        if (isBlank(zp.getPrimaryZoneId())) {
            problems.add("zonePlan.primaryZoneId 不能为空");
        }

        // 副本可用区数量必须与 replicasPerPrimary 一致，避免多配的副本可用区被静默丢弃
        if (replicasPerPrimary == 0) {
            if (replicaZoneCount > 0) {
                problems.add("zonePlan.replicasPerPrimary 为 0 时不得配置 replicaZoneIds");
            }
        } else if (replicaZoneCount == 0) {
            problems.add(affinityMode + " 模式下必须配置 zonePlan.replicaZoneIds，且数量需与 replicasPerPrimary("
                    + replicasPerPrimary + ") 一致");
        } else if (replicaZoneCount != replicasPerPrimary) {
            problems.add("zonePlan.replicaZoneIds 数量(" + replicaZoneCount + ") 必须与 replicasPerPrimary("
                    + replicasPerPrimary + ") 一致");
        }
        if (replicaSubnetCount > 0 && replicaSubnetCount != replicaZoneCount) {
            problems.add("zonePlan.replicaZoneIds 与 replicaSubnetIds 数量必须一致");
        }
        if (replicasPerPrimary > 0 && replicaSubnetCount == 0) {
            problems.add("zonePlan.replicaSubnetIds 不能为空（每个副本都需显式指定子网）");
        }

        // 反亲和：副本可用区不得与主节点可用区相同
        if (!anyMode && replicaZoneCount > 0 && !isBlank(zp.getPrimaryZoneId())) {
            String pZone = zp.getPrimaryZoneId().trim();
            for (String rz : zp.getReplicaZoneIds()) {
                if (pZone.equals(trimToNull(rz))) {
                    problems.add(affinityMode + " 模式下 replicaZoneIds 不能包含主节点可用区 " + pZone);
                    break;
                }
            }
        }
        if (validZones != null && !validZones.isEmpty()) {
            if (!isBlank(zp.getPrimaryZoneId()) && !validZones.contains(zp.getPrimaryZoneId().trim())) {
                problems.add("zonePlan.primaryZoneId 无效: " + zp.getPrimaryZoneId());
            }
            if (zp.getReplicaZoneIds() != null) {
                for (String rz : zp.getReplicaZoneIds()) {
                    if (!isBlank(rz) && !validZones.contains(rz.trim())) {
                        problems.add("zonePlan.replicaZoneIds 包含无效可用区: " + rz);
                    }
                }
            }
        }
        if (subnetsById != null && !subnetsById.isEmpty()) {
            if (!isBlank(zp.getPrimarySubnetId())) {
                Subnet ps = resolveSubnet(subnetsById, zp.getPrimarySubnetId());
                if (ps == null) {
                    problems.add("zonePlan.primarySubnetId 不存在: " + zp.getPrimarySubnetId());
                } else {
                    if (!isBlank(vpcId) && !isBlank(ps.getVpcId()) && !vpcId.trim().equals(ps.getVpcId())) {
                        problems.add("zonePlan.primarySubnetId(" + ps.getSubnetId() + ") 不属于目标 VPC " + vpcId);
                    }
                    if (!isBlank(zp.getPrimaryZoneId()) && !isBlank(ps.getZoneId())
                            && !zp.getPrimaryZoneId().trim().equals(ps.getZoneId())) {
                        problems.add("zonePlan.primarySubnetId(" + ps.getSubnetId() + ") 所在可用区(" + ps.getZoneId()
                                + ")与 primaryZoneId(" + zp.getPrimaryZoneId() + ")不一致");
                    }
                }
            }
            if (zp.getReplicaSubnetIds() != null && !zp.getReplicaSubnetIds().isEmpty()) {
                List<String> replicaZones = zp.getReplicaZoneIds();
                for (int i = 0; i < zp.getReplicaSubnetIds().size(); i++) {
                    String rSubId = zp.getReplicaSubnetIds().get(i);
                    if (isBlank(rSubId)) {
                        continue;
                    }
                    Subnet rs = resolveSubnet(subnetsById, rSubId);
                    if (rs == null) {
                        problems.add("zonePlan.replicaSubnetIds[" + i + "] 不存在: " + rSubId);
                        continue;
                    }
                    if (!isBlank(vpcId) && !isBlank(rs.getVpcId()) && !vpcId.trim().equals(rs.getVpcId())) {
                        problems.add("zonePlan.replicaSubnetIds[" + i + "](" + rs.getSubnetId() + ") 不属于目标 VPC " + vpcId);
                    }
                    if (replicaZones != null && i < replicaZones.size()
                            && !isBlank(replicaZones.get(i)) && !isBlank(rs.getZoneId())
                            && !replicaZones.get(i).trim().equals(rs.getZoneId())) {
                        problems.add("zonePlan.replicaSubnetIds[" + i + "](" + rs.getSubnetId() + ") 所在可用区("
                                + rs.getZoneId() + ")与 replicaZoneIds[" + i + "](" + replicaZones.get(i) + ")不一致");
                    }
                }
            }
        }
    }

    private void validateDiskBounds(Integer systemDiskGb, Integer dataDiskGb, VmRules rules, List<String> problems) {
        int minDisk = rules == null ? 10 : rules.getMinDiskGb();
        int maxDisk = rules == null ? 2048 : rules.getMaxDiskGb();
        if (systemDiskGb != null && (systemDiskGb < minDisk || systemDiskGb > maxDisk)) {
            problems.add("systemDiskGb 必须在 " + minDisk + " 到 " + maxDisk + " GB 之间");
        }
        if (dataDiskGb != null && dataDiskGb != 0 && (dataDiskGb < minDisk || dataDiskGb > maxDisk)) {
            problems.add("dataDiskGb 必须为 0 或在 " + minDisk + " 到 " + maxDisk + " GB 之间");
        }
    }

    private static List<InstanceSpec> resolveDefaultCatalog(Map<String, List<InstanceSpec>> catalogByZone, String zoneId) {
        if (catalogByZone == null || catalogByZone.isEmpty()) {
            return null;
        }
        if (!isBlank(zoneId) && catalogByZone.containsKey(zoneId.trim())) {
            return catalogByZone.get(zoneId.trim());
        }
        if (catalogByZone.containsKey("")) {
            return catalogByZone.get("");
        }
        return catalogByZone.values().iterator().next();
    }

    private static InstanceSpec findSpec(List<InstanceSpec> catalog, String type) {
        if (catalog == null) {
            return null;
        }
        for (InstanceSpec s : catalog) {
            if (s != null && type.equals(s.getInstanceType())) {
                return s;
            }
        }
        return null;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
