package com.sohu.cache.cloud.provider.docker;

import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.RunVmRequest;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DockerCloudProvider 单元测试（基于 FakeDockerEngine）
 */
public class DockerCloudProviderTest {

    private FakeDockerEngine engine;
    private CpaProperties properties;
    private DockerCloudProvider provider;
    private CloudCredential cred;

    @Before
    public void setUp() {
        engine = new FakeDockerEngine();
        engine.addImage("cpa-dev-vm:ubuntu-22.04");
        properties = new CpaProperties();
        properties.getDocker().setEnabled(true);
        properties.getBootstrap().setSshPassword("cachecloud-open");
        provider = new DockerCloudProvider(engine, properties);
        cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");
        cred.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
    }

    @Test
    public void providesLogicalMultiAzZonesSubnetsAndCannedCatalog() {
        assertThat(provider.code()).isEqualTo("docker");
        assertThat(provider.verifyCredential(cred).getArn()).isEqualTo("arn:local:docker:dev");
        assertThat(provider.listRegions(cred)).extracting("regionId").containsExactly("local");
        assertThat(provider.listZones(cred, "local")).extracting("zoneId").containsExactly("devnet-1", "devnet-2");

        List<Subnet> subnets = provider.listSubnets(cred, "local", "vpc-local", null);
        assertThat(subnets).extracting("subnetId").containsExactly("subnet-devnet-1", "subnet-devnet-2");
        assertThat(provider.listSubnets(cred, "local", "vpc-local", "devnet-2")).extracting("subnetId").containsExactly("subnet-devnet-2");
        assertThat(provider.ensureSecurityGroup(cred, "local", "vpc-local", null)).isEqualTo("sg-local");
    }

    @Test
    public void runsStopsStartsRebootsAndDeletesContainersWithLabelsAndStaticIps() {
        RunVmRequest req = new RunVmRequest();
        req.setRegionId("local");
        req.setZoneId("devnet-1");
        req.setVpcId("vpc-local");
        req.setSubnetId("subnet-devnet"); // 别名映射至 subnet-devnet-1
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(2);
        req.setNamePrefix("redis-dev-");
        req.setPlacementRole("PRIMARY");
        req.setVmIds(Arrays.asList(101L, 102L));

        List<String> ids = provider.runInstances(cred, req, "cpa-op-1-devnet-1");
        assertThat(ids).hasSize(2);
        assertThat(engine.networkNames()).contains("cpa-devnet");

        // 幂等校验
        assertThat(provider.runInstances(cred, req, "cpa-op-1-devnet-1")).isEqualTo(ids);

        DockerRunSpec spec0 = engine.getLastRunSpec(ids.get(0));
        assertThat(spec0.getName()).isEqualTo("cpa-vm-101");
        assertThat(spec0.getStaticIp()).isEqualTo("172.28.0.11");
        assertThat(spec0.getCpus()).isEqualTo(2);
        assertThat(spec0.getMemoryMb()).isEqualTo(4096);
        assertThat(spec0.getLabels())
                .containsEntry("cpa.managed", "true")
                .containsEntry("cpa.vmId", "101")
                .containsEntry("cpa.zone", "devnet-1")
                .containsEntry("cpa.role", "PRIMARY")
                .containsEntry("cpa.subnetId", "subnet-devnet-1");

        DockerRunSpec spec1 = engine.getLastRunSpec(ids.get(1));
        assertThat(spec1.getStaticIp()).isEqualTo("172.28.0.12");

        // 未打标容器不应被 listInstances 看见
        DockerRunSpec unmanaged = new DockerRunSpec();
        unmanaged.setName("other-app");
        unmanaged.setImage("cpa-dev-vm:ubuntu-22.04");
        unmanaged.setNetwork("cpa-devnet");
        unmanaged.setCpus(1);
        unmanaged.setMemoryMb(512);
        engine.run(unmanaged);

        List<VmInstance> listed = provider.listInstances(cred, "local", new VmFilter());
        assertThat(listed).hasSize(2);
        assertThat(listed).extracting("instanceId").containsExactlyInAnyOrderElementsOf(ids);

        // stop / start / reboot / delete
        provider.stopInstance(cred, "local", ids.get(0), false);
        assertThat(provider.getInstance(cred, "local", ids.get(0)).getStatus()).isEqualTo(VmStatus.STOPPED);

        provider.startInstance(cred, "local", ids.get(0));
        VmInstance restarted = provider.getInstance(cred, "local", ids.get(0));
        assertThat(restarted.getStatus()).isEqualTo(VmStatus.RUNNING);
        assertThat(restarted.getPrivateIp()).isEqualTo("172.28.0.11");

        provider.rebootInstance(cred, "local", ids.get(0), true);
        assertThat(provider.getInstance(cred, "local", ids.get(0)).getStatus()).isEqualTo(VmStatus.RUNNING);

        provider.deleteInstance(cred, "local", ids.get(0), true, true);
        assertThat(provider.getInstance(cred, "local", ids.get(0))).isNull();
    }

    @Test
    public void deleteInstanceIgnoresReleaseDisksAndForceBecauseContainersHaveNoDisks() {
        RunVmRequest req = new RunVmRequest();
        req.setRegionId("local");
        req.setZoneId("devnet-1");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(1);
        req.setNamePrefix("cpa-vm-");
        List<String> ids = provider.runInstances(cred, req, "tok-docker-del");

        // releaseDisks=false 在 Docker 模式下被忽略（容器没有独立磁盘）
        provider.deleteInstance(cred, "local", ids.get(0), false, false);

        assertThat(provider.getInstance(cred, "local", ids.get(0))).isNull();
    }

    @Test
    public void failsFastWithBuildHintWhenImageIsMissing() {
        RunVmRequest req = new RunVmRequest();
        req.setRegionId("local");
        req.setZoneId("devnet-1");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:missing");
        req.setCount(1);

        assertThatThrownBy(() -> provider.runInstances(cred, req, "tok-missing"))
                .isInstanceOf(ProviderException.class)
                .hasMessageContaining("docker build");
    }

    @Test
    public void refusesToMutateOrExposeUnlabelledContainers() {
        DockerRunSpec unmanaged = new DockerRunSpec();
        unmanaged.setName("cpa-dev-mysql");
        unmanaged.setImage("cpa-dev-vm:ubuntu-22.04");
        unmanaged.setNetwork("cpa-devnet");
        unmanaged.setCpus(1);
        unmanaged.setMemoryMb(512);
        String unmanagedId = engine.run(unmanaged);

        assertThat(provider.getInstance(cred, "local", unmanagedId)).isNull();

        assertThatThrownBy(() -> provider.startInstance(cred, "local", unmanagedId))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "InstanceNotManaged".equals(((ProviderException) e).getProviderErrorCode()));
        assertThatThrownBy(() -> provider.stopInstance(cred, "local", unmanagedId, false))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "InstanceNotManaged".equals(((ProviderException) e).getProviderErrorCode()));
        assertThatThrownBy(() -> provider.rebootInstance(cred, "local", unmanagedId, false))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "InstanceNotManaged".equals(((ProviderException) e).getProviderErrorCode()));
        assertThatThrownBy(() -> provider.deleteInstance(cred, "local", unmanagedId, true, true))
                .isInstanceOf(ProviderException.class)
                .matches(e -> "InstanceNotManaged".equals(((ProviderException) e).getProviderErrorCode()));
        // 容器保持未受影响
        assertThat(engine.inspect(unmanagedId, "cpa-devnet")).isNotNull();
    }

    @Test
    public void rollsBackStartedContainersWhenSecondRunFails() {
        FakeDockerEngine failingEngine = new FakeDockerEngine() {
            private int calls = 0;

            @Override
            public String run(DockerRunSpec spec) {
                calls++;
                if (calls == 2) {
                    throw new ProviderException("docker", "DockerRunFailed", "模拟第二个容器启动失败");
                }
                return super.run(spec);
            }
        };
        failingEngine.addImage("cpa-dev-vm:ubuntu-22.04");
        DockerCloudProvider rollbackProvider = new DockerCloudProvider(failingEngine, properties);

        RunVmRequest req = new RunVmRequest();
        req.setRegionId("local");
        req.setZoneId("devnet-1");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(2);

        assertThatThrownBy(() -> rollbackProvider.runInstances(cred, req, "tok-partial"))
                .isInstanceOf(ProviderException.class);
        assertThat(failingEngine.containerCount()).isEqualTo(0);
    }

    @Test
    public void removesOrphanContainerWhenRunFailsAfterContainerWasCreated() {
        FakeDockerEngine timingOutEngine = new FakeDockerEngine() {
            @Override
            public String run(DockerRunSpec spec) {
                super.run(spec);
                throw new ProviderException("docker", "DockerCliTimeout", "执行 docker 命令超时(30000ms)");
            }
        };
        timingOutEngine.addImage("cpa-dev-vm:ubuntu-22.04");
        DockerCloudProvider timeoutProvider = new DockerCloudProvider(timingOutEngine, properties);

        RunVmRequest req = baseRequest(1);
        req.setVmIds(Collections.singletonList(101L));

        assertThatThrownBy(() -> timeoutProvider.runInstances(cred, req, "tok-timeout"))
                .isInstanceOf(ProviderException.class);
        // 容器已由 daemon 创建但 CLI 未回传 ID：必须按确定性名字回收，不能留下占名占 IP 的孤儿
        assertThat(timingOutEngine.containerCount()).isEqualTo(0);
    }

    @Test
    public void removesLeftoverContainerWithSameNameBeforeRetry() {
        DockerRunSpec leftover = new DockerRunSpec();
        leftover.setName("cpa-vm-101");
        leftover.setImage("cpa-dev-vm:ubuntu-22.04");
        leftover.setNetwork("cpa-devnet");
        leftover.setCpus(2);
        leftover.setMemoryMb(4096);
        leftover.getLabels().put("cpa.managed", "true");
        engine.run(leftover);

        RunVmRequest req = baseRequest(1);
        req.setVmIds(Collections.singletonList(101L));

        List<String> ids = provider.runInstances(cred, req, "tok-retry");

        assertThat(ids).hasSize(1);
        assertThat(engine.getLastRunSpec(ids.get(0)).getLabels()).containsEntry("cpa.vmId", "101");
    }

    @Test
    public void ignoresIdempotentContainersOfDifferentGroupIdentity() {
        RunVmRequest first = baseRequest(1);
        first.setInstanceType("dev-2vcpu-4gb");
        provider.runInstances(cred, first, "tok-collide");

        RunVmRequest second = baseRequest(1);
        second.setInstanceType("dev-1vcpu-2gb");

        List<String> ids = provider.runInstances(cred, second, "tok-collide");

        assertThat(ids).hasSize(1);
        assertThat(engine.getLastRunSpec(ids.get(0)).getLabels())
                .containsEntry("cpa.instanceType", "dev-1vcpu-2gb");
    }

    @Test
    public void rejectsPartialIdempotentGroupInsteadOfReturningFewerContainers() {
        RunVmRequest req = baseRequest(2);
        req.setVmIds(Arrays.asList(101L, 102L));

        DockerRunSpec partial = new DockerRunSpec();
        partial.setName("cpa-vm-101");
        partial.setImage("cpa-dev-vm:ubuntu-22.04");
        partial.setNetwork("cpa-devnet");
        partial.setCpus(2);
        partial.setMemoryMb(4096);
        partial.getLabels().put("cpa.managed", "true");
        partial.getLabels().put("cpa.operation", "tok-partial-group");
        partial.getLabels().put("cpa.zone", "devnet-1");
        partial.getLabels().put("cpa.role", "ANY");
        partial.getLabels().put("cpa.subnetId", "subnet-devnet-1");
        partial.getLabels().put("cpa.instanceType", "dev-2vcpu-4gb");
        engine.run(partial);

        assertThatThrownBy(() -> provider.runInstances(cred, req, "tok-partial-group"))
                .isInstanceOf(ProviderException.class);
    }

    @Test
    public void reportsPerZoneShareOfSharedDockerIpPool() {
        List<Subnet> subnets = provider.listSubnets(cred, "local", "vpc-local", null);

        assertThat(subnets).hasSize(2);
        int capacity = IpAllocator.capacity("172.28.0.0/24");
        // 所有逻辑可用区共用一个 docker bridge 网络，按可用区求和不得超出真实地址池
        assertThat(subnets.get(0).getAvailableIpCount() + subnets.get(1).getAvailableIpCount())
                .isLessThanOrEqualTo(capacity);
        assertThat(subnets.get(0).getAvailableIpCount()).isEqualTo(subnets.get(1).getAvailableIpCount());
    }

    @Test
    public void recordsRequestedSystemDiskSizeOnContainer() {
        RunVmRequest req = baseRequest(1);
        req.setSystemDiskGb(100);

        List<String> ids = provider.runInstances(cred, req, "tok-disk");

        assertThat(engine.getLastRunSpec(ids.get(0)).getLabels()).containsEntry("cpa.diskGb", "100");
        assertThat(provider.getInstance(cred, "local", ids.get(0)).getDiskGb()).isEqualTo(100);
    }

    @Test
    public void launchesWithDifferentClientTokensDoNotBlockEachOther() throws Exception {
        final CountDownLatch firstRunEntered = new CountDownLatch(1);
        final CountDownLatch releaseFirstRun = new CountDownLatch(1);
        FakeDockerEngine blockingEngine = new FakeDockerEngine() {
            @Override
            public String run(DockerRunSpec spec) {
                if ("tok-A".equals(spec.getLabels().get("cpa.operation"))) {
                    firstRunEntered.countDown();
                    try {
                        releaseFirstRun.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.run(spec);
            }
        };
        blockingEngine.addImage("cpa-dev-vm:ubuntu-22.04");
        DockerCloudProvider concurrentProvider = new DockerCloudProvider(blockingEngine, properties);

        CloudCredential otherCred = new CloudCredential();
        otherCred.setId(2L);
        otherCred.setProviderCode("docker");
        otherCred.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<List<String>> first = executor.submit(() -> concurrentProvider.runInstances(cred, baseRequest(1), "tok-A"));
            assertThat(firstRunEntered.await(5, TimeUnit.SECONDS)).isTrue();

            // 另一个凭证的启动不应被全局锁阻塞
            Future<List<String>> second = executor.submit(() -> concurrentProvider.runInstances(otherCred, baseRequest(1), "tok-B"));
            List<String> secondIds = second.get(5, TimeUnit.SECONDS);

            assertThat(secondIds).hasSize(1);
            releaseFirstRun.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).hasSize(1);
        } finally {
            releaseFirstRun.countDown();
            executor.shutdownNow();
        }
    }

    private RunVmRequest baseRequest(int count) {
        RunVmRequest req = new RunVmRequest();
        req.setRegionId("local");
        req.setZoneId("devnet-1");
        req.setVpcId("vpc-local");
        req.setSubnetId("subnet-devnet");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(count);
        req.setNamePrefix("redis-dev-");
        return req;
    }
}
