package com.sohu.cache.web.service.impl;

import com.sohu.cache.entity.DeployInfo;
import com.sohu.cache.util.ConstUtils;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanRequest;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanVO;
import org.apache.commons.lang.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯内存可用区与主从角色亲和编排器（integration §5.4）：
 * 按 machine_info.rack (zoneId) 与 extra_desc (role=PRIMARY|REPLICA|SENTINEL|ANY) 分配主从与哨兵节点，
 * 避免跨可用区主从同区共置，并在容量不足时返回可操作的 shortfalls 缺口说明。
 */
@Component
public class CloudZonePlacementPlanner {

    public static final String MODE_STRICT = "STRICT_ROLE_ZONE";
    public static final String MODE_PREFER = "PREFER_ZONE_SPREAD";

    private static final Pattern ROLE_PATTERN = Pattern.compile("\\brole=(PRIMARY|REPLICA|SENTINEL|ANY)\\b");

    public CloudDeployPlanVO plan(CloudDeployPlanRequest req, List<CandidateHost> rawCandidates) {
        CloudDeployPlanVO result = new CloudDeployPlanVO();
        String topology = StringUtils.isBlank(req.getTopology()) ? "STANDALONE" : req.getTopology().trim().toUpperCase();
        int deployType = resolveDeployType(topology);
        int shards = ("STANDALONE".equals(topology) || "SENTINEL".equals(topology))
                ? 1
                : Math.max(1, req.getShards() == null ? 3 : req.getShards());
        int replicasPerShard = "STANDALONE".equals(topology)
                ? 0
                : Math.max(0, Math.min(2, req.getReplicasPerShard() == null ? 1 : req.getReplicasPerShard()));
        boolean strict = !MODE_PREFER.equalsIgnoreCase(req.getAffinityMode());
        long memMbPerInst = Math.max(1, req.getMemGbPerInstance() == null ? 1 : req.getMemGbPerInstance()) * 1024L;
        int cpuPerInst = Math.max(1, req.getCpuPerInstance() == null ? 1 : req.getCpuPerInstance());

        Set<String> excluded = new HashSet<String>();
        if (req.getExcludeIps() != null) {
            excluded.addAll(req.getExcludeIps());
        }

        List<CandidateHost> pool = new ArrayList<CandidateHost>();
        if (rawCandidates != null) {
            for (CandidateHost h : rawCandidates) {
                if (h != null && StringUtils.isNotBlank(h.getIp()) && !excluded.contains(h.getIp())) {
                    pool.add(h.copy());
                }
            }
        }

        Map<String, Integer> shortfallMissing = new LinkedHashMap<String, Integer>();
        Map<String, Integer> shortfallRequired = new LinkedHashMap<String, Integer>();
        Map<String, Integer> shortfallAvailable = new LinkedHashMap<String, Integer>();

        List<String> replicaZones = req.getReplicaZoneIds() == null
                ? Collections.<String>emptyList()
                : req.getReplicaZoneIds();

        // 1. 分配每个分片的主节点与备节点
        for (int shard = 0; shard < shards; shard++) {
            String primaryZone = req.getPrimaryZoneId();
            CandidateHost master = pickHost(pool, primaryZone, "PRIMARY", strict,
                    Collections.<String>emptySet(), Collections.<String>emptySet(),
                    memMbPerInst, cpuPerInst, result.getWarnings(),
                    "分片 #" + (shard + 1) + " 主节点");
            if (master == null) {
                recordShortfall(shortfallRequired, shortfallAvailable, shortfallMissing,
                        primaryZone, "PRIMARY", countCapable(pool, primaryZone, "PRIMARY", strict, memMbPerInst, cpuPerInst));
                continue;
            }
            master.consume(memMbPerInst, cpuPerInst);

            if (replicasPerShard == 0) {
                result.getDeployInfoList().add(DeployInfo.getRedisInfo(deployType, master.getIp(), (int) memMbPerInst, null));
                continue;
            }

            Set<String> usedIpsInShard = new HashSet<String>();
            usedIpsInShard.add(master.getIp());
            Set<String> forbiddenZones = new HashSet<String>();
            if (StringUtils.isNotBlank(master.getZoneId())) {
                forbiddenZones.add(master.getZoneId());
            }

            for (int r = 0; r < replicasPerShard; r++) {
                String targetReplicaZone = replicaZones.isEmpty()
                        ? null
                        : replicaZones.get(r % replicaZones.size());
                boolean mustAvoidMasterZone = strict
                        || (StringUtils.isNotBlank(targetReplicaZone) && !targetReplicaZone.equals(master.getZoneId()));

                CandidateHost slave = pickHost(pool, targetReplicaZone, "REPLICA", strict,
                        usedIpsInShard, mustAvoidMasterZone ? forbiddenZones : Collections.<String>emptySet(),
                        memMbPerInst, cpuPerInst, result.getWarnings(),
                        "分片 #" + (shard + 1) + " 备节点 #" + (r + 1));
                if (slave == null) {
                    recordShortfall(shortfallRequired, shortfallAvailable, shortfallMissing,
                            targetReplicaZone, "REPLICA",
                            countCapable(pool, targetReplicaZone, "REPLICA", strict, memMbPerInst, cpuPerInst));
                    continue;
                }
                slave.consume(memMbPerInst, cpuPerInst);
                usedIpsInShard.add(slave.getIp());
                result.getDeployInfoList().add(
                        DeployInfo.getRedisInfo(deployType, master.getIp(), (int) memMbPerInst, slave.getIp()));
            }
        }

        // 2. 哨兵拓扑且指定了 sentinelZoneIds 时：默认至少 3 个哨兵节点，跨可用区打散
        if ("SENTINEL".equals(topology) && req.getSentinelZoneIds() != null && !req.getSentinelZoneIds().isEmpty()) {
            List<String> sentinelZones = req.getSentinelZoneIds();
            int sentinelCount = Math.max(3, sentinelZones.size());
            Set<String> usedSentinelIps = new HashSet<String>();
            for (int i = 0; i < sentinelCount; i++) {
                String targetZone = sentinelZones.isEmpty()
                        ? null
                        : sentinelZones.get(i % sentinelZones.size());
                CandidateHost sentinel = pickSentinelHost(pool, targetZone, strict, usedSentinelIps);
                if (sentinel == null) {
                    recordShortfall(shortfallRequired, shortfallAvailable, shortfallMissing,
                            targetZone, "SENTINEL", countSentinelCapable(pool, targetZone, strict, usedSentinelIps));
                    continue;
                }
                sentinel.consume(128L, 0);
                usedSentinelIps.add(sentinel.getIp());
                result.getDeployInfoList().add(DeployInfo.getSentinelInfo(deployType, sentinel.getIp()));
            }
        }

        for (Map.Entry<String, Integer> entry : shortfallMissing.entrySet()) {
            String key = entry.getKey();
            int sep = key.indexOf('|');
            String zone = sep >= 0 ? key.substring(0, sep) : key;
            String role = sep >= 0 ? key.substring(sep + 1) : "ANY";
            int missing = entry.getValue();
            int required = shortfallRequired.get(key);
            int avail = shortfallAvailable.get(key);
            String msg = "可用区 " + (StringUtils.isBlank(zone) ? "<未指定>" : zone)
                    + " 缺少 " + role + " 角色云主机 (需要 " + required + " 台, 可用 " + avail + " 台)";
            result.getShortfalls().add(new CloudDeployPlanVO.Shortfall(zone, role, required, avail, missing, msg));
        }

        return result;
    }

    private CandidateHost pickHost(List<CandidateHost> pool,
                                   String targetZone,
                                   String targetRole,
                                   boolean strict,
                                   Set<String> forbiddenIps,
                                   Set<String> forbiddenZones,
                                   long needMemMb,
                                   int needCpu,
                                   List<String> warnings,
                                   String slotLabel) {
        // 第 1 优先级：目标可用区 + 精确角色标签
        CandidateHost best = findBest(pool, targetZone, targetRole, true, forbiddenIps, forbiddenZones, needMemMb, needCpu);
        if (best != null) {
            return best;
        }
        // 第 2 优先级：目标可用区 + ANY 角色（STRICT 下拒绝反向角色，如 REPLICA/SENTINEL）
        if (!strict) {
            best = findBest(pool, targetZone, "ANY", true, forbiddenIps, forbiddenZones, needMemMb, needCpu);
            if (best != null) {
                return best;
            }
            // PREFER_ZONE_SPREAD：尝试其他可用区（绝不同 IP、优先避开主节点可用区）
            best = findBest(pool, null, targetRole, false, forbiddenIps, forbiddenZones, needMemMb, needCpu);
            if (best == null) {
                best = findBest(pool, null, "ANY", false, forbiddenIps, forbiddenZones, needMemMb, needCpu);
            }
            if (best != null) {
                warnings.add(slotLabel + " 目标可用区 " + targetZone + " 无可用主机，已回落至可用区 "
                        + best.getZoneId() + " (" + best.getIp() + ")");
                return best;
            }
        }
        return null;
    }

    private CandidateHost pickSentinelHost(List<CandidateHost> pool,
                                           String targetZone,
                                           boolean strict,
                                           Set<String> usedSentinelIps) {
        // 优先选择 role=SENTINEL 或 useType=3 且位于目标可用区的主机
        List<CandidateHost> candidates = new ArrayList<CandidateHost>();
        for (CandidateHost h : pool) {
            if (usedSentinelIps.contains(h.getIp())) {
                continue;
            }
            if (StringUtils.isNotBlank(targetZone) && !targetZone.equals(h.getZoneId())) {
                continue;
            }
            boolean sentinelRole = "SENTINEL".equals(h.getPlacementRole()) || h.getUseType() == 3;
            if (strict && !sentinelRole && !"ANY".equals(h.getPlacementRole())) {
                continue;
            }
            if (h.getFreeMemMb() >= 128L) {
                candidates.add(h);
            }
        }
        if (candidates.isEmpty() && !strict) {
            for (CandidateHost h : pool) {
                if (!usedSentinelIps.contains(h.getIp()) && h.getFreeMemMb() >= 128L) {
                    candidates.add(h);
                }
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        Collections.sort(candidates, new Comparator<CandidateHost>() {
            @Override
            public int compare(CandidateHost a, CandidateHost b) {
                boolean sa = "SENTINEL".equals(a.getPlacementRole()) || a.getUseType() == 3;
                boolean sb = "SENTINEL".equals(b.getPlacementRole()) || b.getUseType() == 3;
                if (sa != sb) {
                    return sa ? -1 : 1;
                }
                return Long.compare(b.getFreeMemMb(), a.getFreeMemMb());
            }
        });
        return candidates.get(0);
    }

    private CandidateHost findBest(List<CandidateHost> pool,
                                   String requiredZone,
                                   String requiredRole,
                                   boolean matchExactRole,
                                   Set<String> forbiddenIps,
                                   Set<String> forbiddenZones,
                                   long needMemMb,
                                   int needCpu) {
        List<CandidateHost> eligible = new ArrayList<CandidateHost>();
        for (CandidateHost h : pool) {
            if (forbiddenIps.contains(h.getIp())) {
                continue;
            }
            if (StringUtils.isNotBlank(h.getZoneId()) && forbiddenZones.contains(h.getZoneId())) {
                continue;
            }
            if (StringUtils.isNotBlank(requiredZone) && !requiredZone.equals(h.getZoneId())) {
                continue;
            }
            if (matchExactRole && !requiredRole.equals(h.getPlacementRole())) {
                continue;
            }
            if (h.getFreeMemMb() < needMemMb || h.getFreeCpu() < needCpu) {
                continue;
            }
            eligible.add(h);
        }
        if (eligible.isEmpty()) {
            return null;
        }
        Collections.sort(eligible, new Comparator<CandidateHost>() {
            @Override
            public int compare(CandidateHost a, CandidateHost b) {
                int cmp = Long.compare(b.getFreeMemMb(), a.getFreeMemMb());
                if (cmp != 0) {
                    return cmp;
                }
                return Integer.compare(b.getFreeCpu(), a.getFreeCpu());
            }
        });
        return eligible.get(0);
    }

    private int countCapable(List<CandidateHost> pool, String zone, String role, boolean strict,
                             long needMemMb, int needCpu) {
        int count = 0;
        for (CandidateHost h : pool) {
            if (StringUtils.isNotBlank(zone) && !zone.equals(h.getZoneId())) {
                continue;
            }
            if (strict && !role.equals(h.getPlacementRole())) {
                continue;
            }
            if (h.getFreeMemMb() >= needMemMb && h.getFreeCpu() >= needCpu) {
                count++;
            }
        }
        return count;
    }

    private int countSentinelCapable(List<CandidateHost> pool, String zone, boolean strict, Set<String> usedIps) {
        int count = 0;
        for (CandidateHost h : pool) {
            if (usedIps.contains(h.getIp())) {
                continue;
            }
            if (StringUtils.isNotBlank(zone) && !zone.equals(h.getZoneId())) {
                continue;
            }
            boolean sentinelRole = "SENTINEL".equals(h.getPlacementRole()) || h.getUseType() == 3;
            if (strict && !sentinelRole && !"ANY".equals(h.getPlacementRole())) {
                continue;
            }
            if (h.getFreeMemMb() >= 128L) {
                count++;
            }
        }
        return count;
    }

    private void recordShortfall(Map<String, Integer> reqMap,
                                 Map<String, Integer> availMap,
                                 Map<String, Integer> missMap,
                                 String zone,
                                 String role,
                                 int currentAvail) {
        String key = (zone == null ? "" : zone) + "|" + role;
        reqMap.put(key, (reqMap.containsKey(key) ? reqMap.get(key) : 0) + 1);
        missMap.put(key, (missMap.containsKey(key) ? missMap.get(key) : 0) + 1);
        if (!availMap.containsKey(key)) {
            availMap.put(key, currentAvail);
        }
    }

    private static int resolveDeployType(String topology) {
        if ("CLUSTER".equals(topology)) {
            return ConstUtils.CACHE_TYPE_REDIS_CLUSTER;
        }
        if ("SENTINEL".equals(topology)) {
            return ConstUtils.CACHE_REDIS_SENTINEL;
        }
        return ConstUtils.CACHE_REDIS_STANDALONE;
    }

    public static String extractRole(String extraDesc) {
        if (StringUtils.isBlank(extraDesc)) {
            return "ANY";
        }
        Matcher m = ROLE_PATTERN.matcher(extraDesc);
        return m.find() ? m.group(1) : "ANY";
    }

    /**
     * 候选宿主机轻量视图
     */
    public static final class CandidateHost {
        private final String ip;
        private final String zoneId;
        private final String placementRole;
        private long freeMemMb;
        private int freeCpu;
        private final int useType;

        public CandidateHost(String ip, String zoneId, String placementRole, long freeMemMb, int freeCpu, int useType) {
            this.ip = ip;
            this.zoneId = zoneId;
            this.placementRole = StringUtils.isBlank(placementRole) ? "ANY" : placementRole;
            this.freeMemMb = Math.max(0L, freeMemMb);
            this.freeCpu = Math.max(0, freeCpu);
            this.useType = useType;
        }

        public CandidateHost copy() {
            return new CandidateHost(ip, zoneId, placementRole, freeMemMb, freeCpu, useType);
        }

        public void consume(long memMb, int cpu) {
            this.freeMemMb = Math.max(0L, this.freeMemMb - memMb);
            this.freeCpu = Math.max(0, this.freeCpu - cpu);
        }

        public String getIp() {
            return ip;
        }

        public String getZoneId() {
            return zoneId;
        }

        public String getPlacementRole() {
            return placementRole;
        }

        public long getFreeMemMb() {
            return freeMemMb;
        }

        public int getFreeCpu() {
            return freeCpu;
        }

        public int getUseType() {
            return useType;
        }
    }
}
