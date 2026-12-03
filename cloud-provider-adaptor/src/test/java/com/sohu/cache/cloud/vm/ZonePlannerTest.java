package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ZonePlanner 纯逻辑单元测试：覆盖主从 ZonePlan 交错槽位分配与 zoneSubnets 轮询
 */
public class ZonePlannerTest {

    private final ZonePlanner planner = new ZonePlanner();

    @Test
    public void interleavesPrimaryAndReplicaSlotsPerShardWithZonePlan() {
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-1");
        zp.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        zp.setReplicaSubnetIds(Collections.singletonList("subnet-devnet-2"));
        zp.setReplicasPerPrimary(1);
        zp.setAffinityMode("STRICT_ROLE_ZONE");

        List<ZonePlanner.VmPlacementSlot> slots = planner.planSlots(4, zp, null, null, null, null, null);

        assertThat(slots).hasSize(4);
        assertThat(slots.get(0).getPlacementRole()).isEqualTo("PRIMARY");
        assertThat(slots.get(0).getZoneId()).isEqualTo("devnet-1");
        assertThat(slots.get(0).getSubnetId()).isEqualTo("subnet-devnet-1");
        assertThat(slots.get(0).getShardIndex()).isEqualTo(0);

        assertThat(slots.get(1).getPlacementRole()).isEqualTo("REPLICA");
        assertThat(slots.get(1).getZoneId()).isEqualTo("devnet-2");
        assertThat(slots.get(1).getSubnetId()).isEqualTo("subnet-devnet-2");
        assertThat(slots.get(1).getShardIndex()).isEqualTo(0);

        assertThat(slots.get(2).getPlacementRole()).isEqualTo("PRIMARY");
        assertThat(slots.get(2).getShardIndex()).isEqualTo(1);
        assertThat(slots.get(3).getPlacementRole()).isEqualTo("REPLICA");
        assertThat(slots.get(3).getShardIndex()).isEqualTo(1);
    }

    @Test
    public void cyclesThroughAllConfiguredReplicaZonesAcrossShards() {
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-1");
        zp.setReplicaZoneIds(Arrays.asList("devnet-2", "devnet-3"));
        zp.setReplicaSubnetIds(Arrays.asList("subnet-devnet-2", "subnet-devnet-3"));
        zp.setReplicasPerPrimary(1);
        zp.setAffinityMode("ANTI_AFFINITY");

        List<ZonePlanner.VmPlacementSlot> slots = planner.planSlots(4, zp, null, null, null, null, null);

        assertThat(slots).hasSize(4);
        assertThat(slots.get(1).getPlacementRole()).isEqualTo("REPLICA");
        assertThat(slots.get(1).getZoneId()).isEqualTo("devnet-2");
        assertThat(slots.get(1).getSubnetId()).isEqualTo("subnet-devnet-2");
        assertThat(slots.get(3).getPlacementRole()).isEqualTo("REPLICA");
        assertThat(slots.get(3).getZoneId()).isEqualTo("devnet-3");
        assertThat(slots.get(3).getSubnetId()).isEqualTo("subnet-devnet-3");
    }

    @Test
    public void roundRobinsZoneSubnetsWithDefaultZoneFirst() {
        CreateVmRequest.ZoneSubnet zs1 = new CreateVmRequest.ZoneSubnet();
        zs1.setZoneId("zone-a");
        zs1.setSubnetId("sub-a");
        CreateVmRequest.ZoneSubnet zs2 = new CreateVmRequest.ZoneSubnet();
        zs2.setZoneId("zone-b");
        zs2.setSubnetId("sub-b");

        List<ZonePlanner.VmPlacementSlot> slots = planner.planSlots(
                3, null, null, null, Arrays.asList(zs1, zs2), "SENTINEL", "zone-b");

        assertThat(slots).hasSize(3);
        assertThat(slots.get(0).getZoneId()).isEqualTo("zone-b");
        assertThat(slots.get(0).getPlacementRole()).isEqualTo("SENTINEL");
        assertThat(slots.get(1).getZoneId()).isEqualTo("zone-a");
        assertThat(slots.get(2).getZoneId()).isEqualTo("zone-b");
    }
}
