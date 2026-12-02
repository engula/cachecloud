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
import java.util.List;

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
        provider.deleteInstance(cred, "mock-region-1", vmId);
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
}
