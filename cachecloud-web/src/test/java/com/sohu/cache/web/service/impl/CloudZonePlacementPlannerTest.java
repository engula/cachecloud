package com.sohu.cache.web.service.impl;

import com.sohu.cache.entity.DeployInfo;
import com.sohu.cache.util.ConstUtils;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanRequest;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanVO;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * CloudZonePlacementPlanner 纯逻辑单元测试：覆盖跨可用区主从亲和、STRICT 缺口、PREFER 告警与哨兵打散
 */
public class CloudZonePlacementPlannerTest {

    private final CloudZonePlacementPlanner planner = new CloudZonePlacementPlanner();

    @Test
    public void strictModePairsPrimaryAndReplicaAcrossZonesHonoringRoleLabels() {
        List<CloudZonePlacementPlanner.CandidateHost> hosts = Arrays.asList(
                host("10.228.0.11", "devnet-1", "PRIMARY", 4, 2, 0, 0),
                host("10.228.0.12", "devnet-2", "REPLICA", 4, 2, 0, 0)
        );

        CloudDeployPlanRequest req = new CloudDeployPlanRequest();
        req.setTopology("SENTINEL");
        req.setShards(1);
        req.setReplicasPerShard(1);
        req.setPrimaryZoneId("devnet-1");
        req.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        req.setAffinityMode("STRICT_ROLE_ZONE");
        req.setMemGbPerInstance(1);

        CloudDeployPlanVO plan = planner.plan(req, hosts);

        assertTrue(plan.getShortfalls().isEmpty());
        DeployInfo dataNode = findFirstDataNode(plan.getDeployInfoList());
        assertEquals(Integer.valueOf(ConstUtils.CACHE_REDIS_SENTINEL), dataNode.getDeployType());
        assertEquals("10.228.0.11", dataNode.getMasterIp());
        assertEquals("10.228.0.12", dataNode.getSlaveIp());
        assertEquals(Integer.valueOf(1024), dataNode.getMemSize());
    }

    @Test
    public void strictModeReturnsActionableShortfallInsteadOfCoLocatingSameAz() {
        // devnet-1 有 2 台 PRIMARY，但 devnet-2 仅 1 台 REPLICA，申请 2 个分片各 1 备
        List<CloudZonePlacementPlanner.CandidateHost> hosts = Arrays.asList(
                host("10.228.0.11", "devnet-1", "PRIMARY", 8, 4, 0, 0),
                host("10.228.0.12", "devnet-2", "REPLICA", 2, 1, 0, 0) // 仅能放 1 个实例（cpu=1）
        );

        CloudDeployPlanRequest req = new CloudDeployPlanRequest();
        req.setTopology("CLUSTER");
        req.setShards(2);
        req.setReplicasPerShard(1);
        req.setPrimaryZoneId("devnet-1");
        req.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        req.setAffinityMode("STRICT_ROLE_ZONE");
        req.setMemGbPerInstance(1);
        req.setCpuPerInstance(1);

        CloudDeployPlanVO plan = planner.plan(req, hosts);

        assertFalse(plan.getShortfalls().isEmpty());
        CloudDeployPlanVO.Shortfall sf = plan.getShortfalls().get(0);
        assertEquals("devnet-2", sf.getZoneId());
        assertEquals("REPLICA", sf.getPlacementRole());
        assertEquals(2, sf.getRequired());
        assertEquals(1, sf.getAvailable());
        assertEquals(1, sf.getMissing());
        assertTrue(sf.getMessage().contains("devnet-2"));
    }

    @Test
    public void reportsBothPrimaryAndReplicaShortfallsWhenMasterFails() {
        CloudDeployPlanRequest req = new CloudDeployPlanRequest();
        req.setTopology("CLUSTER");
        req.setShards(1);
        req.setReplicasPerShard(1);
        req.setPrimaryZoneId("devnet-1");
        req.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        req.setAffinityMode("STRICT_ROLE_ZONE");
        req.setMemGbPerInstance(1);

        CloudDeployPlanVO plan = planner.plan(req, Collections.<CloudZonePlacementPlanner.CandidateHost>emptyList());

        assertEquals(2, plan.getShortfalls().size());
        assertEquals("PRIMARY", plan.getShortfalls().get(0).getPlacementRole());
        assertEquals("REPLICA", plan.getShortfalls().get(1).getPlacementRole());
        assertEquals(1, plan.getShortfalls().get(1).getRequired());
        assertEquals(0, plan.getShortfalls().get(1).getAvailable());
    }

    @Test
    public void preferZoneSpreadPreservesRolePriorityAcrossZonesAndAvoidsMasterZoneWhenReplicaZonesEmpty() {
        // devnet-2 无机器；devnet-3 同时有一台大内存 SENTINEL 和一台 REPLICA，回落时应优先选择 REPLICA 而非 SENTINEL
        List<CloudZonePlacementPlanner.CandidateHost> hosts = Arrays.asList(
                host("10.228.0.11", "devnet-1", "PRIMARY", 4, 2, 0, 0),
                host("10.228.0.31", "devnet-3", "SENTINEL", 16, 8, 0, 0),
                host("10.228.0.32", "devnet-3", "REPLICA", 4, 2, 0, 0)
        );
        CloudDeployPlanRequest req = new CloudDeployPlanRequest();
        req.setTopology("CLUSTER");
        req.setShards(1);
        req.setReplicasPerShard(1);
        req.setPrimaryZoneId("devnet-1");
        req.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        req.setAffinityMode("PREFER_ZONE_SPREAD");
        req.setMemGbPerInstance(1);

        CloudDeployPlanVO plan = planner.plan(req, hosts);
        assertTrue(plan.getShortfalls().isEmpty());
        assertEquals("10.228.0.32", plan.getDeployInfoList().get(0).getSlaveIp());

        // replicaZoneIds 为空时，PREFER 模式仍优先避开主节点所在可用区 devnet-1
        List<CloudZonePlacementPlanner.CandidateHost> hosts2 = Arrays.asList(
                host("10.228.0.11", "devnet-1", "PRIMARY", 8, 4, 0, 0),
                host("10.228.0.12", "devnet-1", "REPLICA", 16, 8, 0, 0),
                host("10.228.0.21", "devnet-2", "REPLICA", 4, 2, 0, 0)
        );
        CloudDeployPlanRequest req2 = new CloudDeployPlanRequest();
        req2.setTopology("CLUSTER");
        req2.setShards(1);
        req2.setReplicasPerShard(1);
        req2.setPrimaryZoneId("devnet-1");
        req2.setAffinityMode("PREFER_ZONE_SPREAD");
        req2.setMemGbPerInstance(1);

        CloudDeployPlanVO plan2 = planner.plan(req2, hosts2);
        assertEquals("10.228.0.21", plan2.getDeployInfoList().get(0).getSlaveIp());
    }

    @Test
    public void preferZoneSpreadFallsBackWithWarningAndNeverSameIp() {
        List<CloudZonePlacementPlanner.CandidateHost> hosts = Arrays.asList(
                host("10.228.0.11", "devnet-1", "ANY", 4, 2, 0, 0),
                host("10.228.0.12", "devnet-3", "ANY", 4, 2, 0, 0)
        );

        CloudDeployPlanRequest req = new CloudDeployPlanRequest();
        req.setTopology("CLUSTER");
        req.setShards(1);
        req.setReplicasPerShard(1);
        req.setPrimaryZoneId("devnet-1");
        req.setReplicaZoneIds(Collections.singletonList("devnet-2")); // devnet-2 无机器，回落至 devnet-3
        req.setAffinityMode("PREFER_ZONE_SPREAD");
        req.setMemGbPerInstance(1);

        CloudDeployPlanVO plan = planner.plan(req, hosts);

        assertTrue(plan.getShortfalls().isEmpty());
        assertFalse(plan.getWarnings().isEmpty());
        DeployInfo info = plan.getDeployInfoList().get(0);
        assertEquals("10.228.0.11", info.getMasterIp());
        assertEquals("10.228.0.12", info.getSlaveIp());
        assertNotEquals(info.getMasterIp(), info.getSlaveIp());
    }

    @Test
    public void sentinelTopologySpreadsSentinelsAcrossZones() {
        List<CloudZonePlacementPlanner.CandidateHost> hosts = Arrays.asList(
                host("10.228.0.11", "devnet-1", "PRIMARY", 4, 2, 0, 0),
                host("10.228.0.12", "devnet-2", "REPLICA", 4, 2, 0, 0),
                host("10.228.0.21", "devnet-1", "SENTINEL", 4, 2, 0, 3),
                host("10.228.0.22", "devnet-2", "SENTINEL", 4, 2, 0, 3),
                host("10.228.0.23", "devnet-3", "SENTINEL", 4, 2, 0, 3)
        );

        CloudDeployPlanRequest req = new CloudDeployPlanRequest();
        req.setTopology("SENTINEL");
        req.setShards(1);
        req.setReplicasPerShard(1);
        req.setPrimaryZoneId("devnet-1");
        req.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        req.setSentinelZoneIds(Arrays.asList("devnet-1", "devnet-2", "devnet-3"));
        req.setAffinityMode("STRICT_ROLE_ZONE");
        req.setMemGbPerInstance(1);

        CloudDeployPlanVO plan = planner.plan(req, hosts);

        assertTrue(plan.getShortfalls().isEmpty());
        int sentinelCount = 0;
        for (DeployInfo d : plan.getDeployInfoList()) {
            if (d.getSentinelIp() != null) {
                sentinelCount++;
            }
        }
        assertEquals(3, sentinelCount);
    }

    @Test
    public void parsesRoleFromExtraDesc() {
        assertEquals("PRIMARY", CloudZonePlacementPlanner.extractRole(
                "cloud-provider-adaptor vmId=1 provider=docker region=local zone=devnet-1 role=PRIMARY instanceId=abc"));
        assertEquals("ANY", CloudZonePlacementPlanner.extractRole("manual machine"));
        assertEquals("ANY", CloudZonePlacementPlanner.extractRole(null));
    }

    private CloudZonePlacementPlanner.CandidateHost host(String ip, String zone, String role,
                                                         int memGb, int cpu, int usedInstances, int useType) {
        return new CloudZonePlacementPlanner.CandidateHost(ip, zone, role, memGb * 1024L, cpu - usedInstances, useType);
    }

    private DeployInfo findFirstDataNode(List<DeployInfo> list) {
        for (DeployInfo d : list) {
            if (d.getMasterIp() != null) {
                return d;
            }
        }
        throw new AssertionError("missing master deploy info");
    }
}
