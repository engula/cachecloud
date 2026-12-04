package com.sohu.cache.cloud.provider.mock;

import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.RunVmRequest;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MockCloudProvider 单元测试
 */
public class MockCloudProviderTest {

    private MockCloudProvider provider;
    private CloudCredential cred;

    @Before
    public void setUp() {
        provider = new MockCloudProvider();
        cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("mock");
        cred.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
    }

    @Test
    public void verifiesCredentialAndProvidesCannedCatalog() {
        CallerIdentity identity = provider.verifyCredential(cred);

        assertThat(provider.code()).isEqualTo("mock");
        assertThat(identity.getArn()).isEqualTo("arn:aws:sts::000000000000:assumed-role/mock/mock");
        assertThat(provider.listRegions(cred)).isNotEmpty();
        assertThat(provider.listZones(cred, "mock-region-1")).hasSize(2);
        assertThat(provider.listInstanceSpecs(cred, "mock-region-1", "mock-zone-a")).isNotEmpty();
        assertThat(provider.listImages(cred, "mock-region-1", "ubuntu")).isNotEmpty();
        assertThat(provider.ensureSecurityGroup(cred, "mock-region-1", "vpc-mock-1", null)).isEqualTo("sg-mock");
    }

    @Test
    public void advancesInstanceLifecycleAcrossPollsAndHonorsClientTokenIdempotency() {
        RunVmRequest req = new RunVmRequest();
        req.setRegionId("mock-region-1");
        req.setZoneId("mock-zone-a");
        req.setVpcId("vpc-mock-1");
        req.setSubnetId("subnet-mock-a");
        req.setInstanceType("mock-2vcpu-4gb");
        req.setImageId("img-ubuntu-22");
        req.setCount(2);
        req.setNamePrefix("redis-mock-");
        req.setPlacementRole("PRIMARY");

        List<String> ids = provider.runInstances(cred, req, "tok-1");
        List<String> retryIds = provider.runInstances(cred, req, "tok-1");
        assertThat(ids).hasSize(2).isEqualTo(retryIds);

        VmFilter filter = new VmFilter();
        filter.setInstanceIds(ids);

        // 首次 listInstances: PENDING -> STARTING
        List<VmInstance> firstPoll = provider.listInstances(cred, "mock-region-1", filter);
        assertThat(firstPoll).hasSize(2);
        assertThat(firstPoll).allSatisfy(vm -> {
            assertThat(vm.getStatus()).isEqualTo(VmStatus.STARTING);
            assertThat(vm.getPrivateIp()).startsWith("192.0.2.");
            assertThat(vm.getPlacementRole()).isEqualTo("PRIMARY");
        });

        // 第二次 listInstances: STARTING -> RUNNING
        List<VmInstance> secondPoll = provider.listInstances(cred, "mock-region-1", filter);
        assertThat(secondPoll).allSatisfy(vm -> assertThat(vm.getStatus()).isEqualTo(VmStatus.RUNNING));

        // stop -> STOPPING -> STOPPED
        String vmId = ids.get(0);
        provider.stopInstance(cred, "mock-region-1", vmId, false);
        assertThat(provider.getInstance(cred, "mock-region-1", vmId).getStatus()).isEqualTo(VmStatus.STOPPED);

        // start -> STARTING -> RUNNING
        provider.startInstance(cred, "mock-region-1", vmId);
        assertThat(provider.getInstance(cred, "mock-region-1", vmId).getStatus()).isEqualTo(VmStatus.RUNNING);

        // delete -> TERMINATING -> TERMINATED -> null
        provider.deleteInstance(cred, "mock-region-1", vmId, true, true);
        assertThat(provider.getInstance(cred, "mock-region-1", vmId).getStatus()).isEqualTo(VmStatus.TERMINATED);
        assertThat(provider.getInstance(cred, "mock-region-1", vmId)).isNull();
    }

@Test
    public void createsListsAndDeletesVpcsAndSubnets() {
        String vpcId = provider.createVpc(cred, "mock-region-1", "test-vpc", "10.99.0.0/16", "desc");
        assertThat(provider.listVpcs(cred, "mock-region-1", Collections.singletonList(vpcId))).hasSize(1);

        String subnetId = provider.createSubnet(cred, "mock-region-1", "mock-zone-a", vpcId, "sub-1", "10.99.1.0/24");
        assertThat(provider.listSubnets(cred, "mock-region-1", vpcId, "mock-zone-a")).hasSize(1);

        provider.deleteSubnet(cred, "mock-region-1", subnetId);
        assertThat(provider.listSubnets(cred, "mock-region-1", vpcId, "mock-zone-a")).isEmpty();

        provider.deleteVpc(cred, "mock-region-1", vpcId);
        assertThat(provider.listVpcs(cred, "mock-region-1", Collections.singletonList(vpcId))).isEmpty();
    }

    @Test
    public void returnsSameInstanceIdsForSameTokenAfterInstanceWasDeleted() {
        RunVmRequest req = baseRequest(1);
        List<String> ids = provider.runInstances(cred, req, "tok-retry");

        provider.deleteInstance(cred, "mock-region-1", ids.get(0), true, true);
        // 轮询一次让实例进入 TERMINATED 并从实例表移除
        assertThat(provider.getInstance(cred, "mock-region-1", ids.get(0)).getStatus()).isEqualTo(VmStatus.TERMINATED);
        assertThat(provider.getInstance(cred, "mock-region-1", ids.get(0))).isNull();

        List<String> retryIds = provider.runInstances(cred, req, "tok-retry");

        assertThat(retryIds).isEqualTo(ids);
        assertThat(provider.getInstance(cred, "mock-region-1", ids.get(0))).isNotNull();
    }

    @Test
    public void allocatesPrivateIpInsideRequestedSubnet() {
        RunVmRequest req = baseRequest(1);
        req.setSubnetId("subnet-mock-b");

        List<String> ids = provider.runInstances(cred, req, "tok-subnet-b");

        String ip = provider.getInstance(cred, "mock-region-1", ids.get(0)).getPrivateIp();
        assertThat(ip).startsWith("192.0.2.");
        // subnet-mock-b 是 192.0.2.128/25，可用主机地址为 .129 - .254
        assertThat(lastOctet(ip)).isBetween(129, 254);
    }

    @Test
    public void neverAllocatesDuplicatePrivateIp() {
        Set<String> ips = new HashSet<String>();
        for (int i = 0; i < 248; i++) {
            RunVmRequest req = baseRequest(1);
            req.setSubnetId(i % 2 == 0 ? "subnet-mock-a" : "subnet-mock-b");
            List<String> ids = provider.runInstances(cred, req, "tok-ips-" + i);
            String ip = provider.getInstance(cred, "mock-region-1", ids.get(0)).getPrivateIp();
            assertThat(ips.add(ip)).as("私网 IP 不得重复: %s", ip).isTrue();
        }
    }

    private static int lastOctet(String ip) {
        return Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
    }

    @Test
    public void rebootsInstanceThroughRebootingState() {
        RunVmRequest req = baseRequest(1);
        List<String> ids = provider.runInstances(cred, req, "tok-reboot");
        String vmId = ids.get(0);
        provider.listInstances(cred, "mock-region-1", null);
        provider.listInstances(cred, "mock-region-1", null);
        assertThat(provider.getInstance(cred, "mock-region-1", vmId).getStatus()).isEqualTo(VmStatus.RUNNING);

        provider.rebootInstance(cred, "mock-region-1", vmId, false);

        assertThat(provider.getInstance(cred, "mock-region-1", vmId).getStatus()).isEqualTo(VmStatus.REBOOTING);
        assertThat(provider.getInstance(cred, "mock-region-1", vmId).getStatus()).isEqualTo(VmStatus.RUNNING);
    }

    private RunVmRequest baseRequest(int count) {
        RunVmRequest req = new RunVmRequest();
        req.setRegionId("mock-region-1");
        req.setZoneId("mock-zone-a");
        req.setVpcId("vpc-mock-1");
        req.setSubnetId("subnet-mock-a");
        req.setInstanceType("mock-2vcpu-4gb");
        req.setImageId("img-ubuntu-22");
        req.setCount(count);
        req.setNamePrefix("redis-mock-");
        req.setPlacementRole("PRIMARY");
        return req;
    }
}
