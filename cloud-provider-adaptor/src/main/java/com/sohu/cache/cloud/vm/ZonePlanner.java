package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 纯逻辑可用区与角色槽位规划器（§3.7）：
 * 支持主从可用区方案（ZonePlan）、多可用区轮询（zoneSubnets）及单可用区/单子网分配。
 */
@Component
public class ZonePlanner {

    public List<VmPlacementSlot> planSlots(int count,
                                           CreateVmRequest.ZonePlan zonePlan,
                                           String fallbackZoneId,
                                           String fallbackSubnetId,
                                           List<CreateVmRequest.ZoneSubnet> zoneSubnets,
                                           String requestedRole,
                                           String defaultZone) {
        int safeCount = Math.max(1, count);
        List<VmPlacementSlot> slots = new ArrayList<VmPlacementSlot>(safeCount);

        // 1. 显式主从可用区方案：每组 (1 + replicasPerPrimary) 个槽位交错分布 PRIMARY + REPLICA
        if (zonePlan != null) {
            int replicasPerPrimary = zonePlan.getReplicasPerPrimary() == null
                    ? 1 : Math.max(0, zonePlan.getReplicasPerPrimary());
            int groupSize = 1 + replicasPerPrimary;
            List<String> replicaZones = zonePlan.getReplicaZoneIds();
            List<String> replicaSubnets = zonePlan.getReplicaSubnetIds();
            // 副本序号跨分片递增，保证所有已配置的副本可用区/子网都会被用到
            int replicaCounter = 0;
            for (int i = 0; i < safeCount; i++) {
                int shardIdx = i / groupSize;
                int offset = i % groupSize;
                if (offset == 0 || replicaZones == null || replicaZones.isEmpty()) {
                    slots.add(new VmPlacementSlot(
                            i,
                            offset == 0 ? "PRIMARY" : "REPLICA",
                            shardIdx,
                            trimToNull(zonePlan.getPrimaryZoneId()),
                            trimToNull(zonePlan.getPrimarySubnetId())));
                } else {
                    int repIdx = replicaCounter++;
                    String rz = trimToNull(replicaZones.get(repIdx % replicaZones.size()));
                    String rs = (replicaSubnets != null && !replicaSubnets.isEmpty())
                            ? trimToNull(replicaSubnets.get(repIdx % replicaSubnets.size()))
                            : null;
                    slots.add(new VmPlacementSlot(i, "REPLICA", shardIdx, rz, rs));
                }
            }
            return slots;
        }

        String role = isBlank(requestedRole) ? "ANY" : requestedRole.trim().toUpperCase();

        // 2. zoneSubnets 轮询（若配置了 defaultZone，优先排在首位）
        if (zoneSubnets != null && !zoneSubnets.isEmpty()) {
            List<CreateVmRequest.ZoneSubnet> ordered = orderZoneSubnets(zoneSubnets, defaultZone);
            for (int i = 0; i < safeCount; i++) {
                CreateVmRequest.ZoneSubnet zs = ordered.get(i % ordered.size());
                slots.add(new VmPlacementSlot(i, role, i, trimToNull(zs.getZoneId()), trimToNull(zs.getSubnetId())));
            }
            return slots;
        }

        // 3. 单可用区/单子网回落
        String zone = trimToNull(fallbackZoneId);
        if (zone == null) {
            zone = trimToNull(defaultZone);
        }
        String subnet = trimToNull(fallbackSubnetId);
        for (int i = 0; i < safeCount; i++) {
            slots.add(new VmPlacementSlot(i, role, i, zone, subnet));
        }
        return slots;
    }

    private static List<CreateVmRequest.ZoneSubnet> orderZoneSubnets(List<CreateVmRequest.ZoneSubnet> src,
                                                                     String defaultZone) {
        if (isBlank(defaultZone)) {
            return src;
        }
        String target = defaultZone.trim();
        List<CreateVmRequest.ZoneSubnet> first = new ArrayList<CreateVmRequest.ZoneSubnet>();
        List<CreateVmRequest.ZoneSubnet> rest = new ArrayList<CreateVmRequest.ZoneSubnet>();
        for (CreateVmRequest.ZoneSubnet zs : src) {
            if (zs == null) {
                continue;
            }
            if (target.equals(trimToNull(zs.getZoneId()))) {
                first.add(zs);
            } else {
                rest.add(zs);
            }
        }
        first.addAll(rest);
        return first.isEmpty() ? src : first;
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

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class VmPlacementSlot {
        private int slotIndex;
        private String placementRole;
        private int shardIndex;
        private String zoneId;
        private String subnetId;
    }
}
