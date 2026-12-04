package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.operation.OperationService;
import com.sohu.cache.cloud.operation.dao.CloudOperationDao;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.operation.entity.CloudOperation;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.MetadataService;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.RunVmRequest;
import com.sohu.cache.cloud.provider.model.SecurityGroupSpec;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Zone;
import com.sohu.cache.cloud.vm.dao.CloudVmDao;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.EstimateVmResponse;
import com.sohu.cache.cloud.vm.dto.LaunchSettingVO;
import com.sohu.cache.cloud.vm.dto.SyncVmRequest;
import com.sohu.cache.cloud.vm.dto.SyncVmResponse;
import com.sohu.cache.cloud.vm.dto.VmVO;
import com.sohu.cache.cloud.vm.entity.CloudVm;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * VmService 单元测试：覆盖创建校验、批量创建与回滚、估算、启停重启、删除保护、同步纳管与主机池回写
 */
public class VmServiceTest {

    private CloudVmDao vmDao;
    private CloudOperationDao operationDao;
    private OperationService operationService;
    private CredentialService credentialService;
    private CloudProviderRegistry providerRegistry;
    private CloudProvider provider;
    private MetadataService metadataService;
    private SshKeyPairService sshKeyPairService;
    private VmBootstrapService bootstrapService;
    private CpaProperties properties;
    private VmRules vmRules;
    private VmService vmService;

    private AtomicLong vmIdSeq;
    private AtomicLong opIdSeq;

    @Before
    public void setUp() {
        vmDao = mock(CloudVmDao.class);
        operationDao = mock(CloudOperationDao.class);
        credentialService = mock(CredentialService.class);
        providerRegistry = mock(CloudProviderRegistry.class);
        provider = mock(CloudProvider.class);
        metadataService = mock(MetadataService.class);
        sshKeyPairService = mock(SshKeyPairService.class);

        properties = new CpaProperties();
        properties.getVm().getDefaultInstanceType().put("docker", "dev-2vcpu-4gb");
        properties.getBootstrap().setSshPassword("unit-test-ssh-pass-123");
        vmRules = new VmRules(properties);

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);
        operationService = new OperationService(operationDao, fixedClock);
        bootstrapService = new VmBootstrapService(properties, providerRegistry, sshKeyPairService);

        vmIdSeq = new AtomicLong(100L);
        opIdSeq = new AtomicLong(500L);

        doAnswer(inv -> {
            CloudVm vm = inv.getArgument(0);
            vm.setId(vmIdSeq.incrementAndGet());
            return 1;
        }).when(vmDao).insert(any(CloudVm.class));

        doAnswer(inv -> {
            CloudOperation op = inv.getArgument(0);
            op.setId(opIdSeq.incrementAndGet());
            return 1;
        }).when(operationDao).insert(any(CloudOperation.class));

        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");
        cred.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        when(credentialService.loadDto(1L)).thenReturn(cred);
        when(credentialService.loadDtoForWrite(1L)).thenReturn(cred);
        when(providerRegistry.get("docker")).thenReturn(provider);

        Subnet s1 = new Subnet("subnet-devnet-1", "vpc-local", "devnet-1", "subnet-devnet-1", "10.228.0.0/24", 240);
        Subnet s2 = new Subnet("subnet-devnet-2", "vpc-local", "devnet-2", "subnet-devnet-2", "10.228.0.0/24", 240);
        when(provider.listSubnets(eq(cred), eq("local"), eq("vpc-local"), isNull()))
                .thenReturn(Arrays.asList(s1, s2));
        when(provider.ensureSecurityGroup(eq(cred), eq("local"), eq("vpc-local"), any(SecurityGroupSpec.class)))
                .thenReturn("sg-local");
        when(sshKeyPairService.ensure(eq(cred), eq("local")))
                .thenReturn(new SshKeyPairRef("local-docker", "local-docker", false));

        InstanceSpec eligible = spec("dev-2vcpu-4gb", 2, 4096, "x86_64", true, null);
        InstanceSpec small = spec("dev-1vcpu-2gb", 1, 2048, "x86_64", false, "BELOW_FLOOR");
        when(metadataService.listInstanceSpecs(1L, "local", "devnet-1"))
                .thenReturn(Arrays.asList(small, eligible));

        vmService = new VmService(vmDao, credentialService, providerRegistry, metadataService,
                operationService, bootstrapService, vmRules, properties);
    }

    @Test
    public void createBatchPersistsRowsBackfillsInstanceIdsAndReturnsVmIds() {
        CreateVmRequest req = validCreateRequest();
        req.setCount(2);
        req.setSubnetId("subnet-devnet"); // 验证 docker 别名兼容

        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Arrays.asList("cid-1", "cid-2"));

        OperationVO op = vmService.create(req, "cachecloud-web");

        assertEquals(OperationService.STATUS_RUNNING, op.getStatus());
        assertEquals(OperationAction.CREATE_VM.name(), op.getAction());
        assertEquals(Arrays.asList(101L, 102L), op.getVmIds());
        verify(vmDao, times(2)).insert(any(CloudVm.class));
        verify(vmDao, times(2)).updateSelective(any(CloudVm.class));

        ArgumentCaptor<CloudOperation> opCaptor = ArgumentCaptor.forClass(CloudOperation.class);
        verify(operationDao).insert(opCaptor.capture());
        String requestJson = opCaptor.getValue().getRequestJson();
        assertNotNull(requestJson);
        assertFalse(requestJson.contains("userData"));
        assertFalse(requestJson.contains("unit-test-ssh-pass-123"));
        assertFalse(requestJson.contains("sshPassword"));
        assertFalse(requestJson.contains("sshPublicKey"));
    }

    @Test
    public void createRejectsInvalidCountChargeTypeSpecAndSubnet() {
        CreateVmRequest badCount = validCreateRequest();
        badCount.setCount(11);
        assertInvalidParam(() -> vmService.create(badCount, "cachecloud-web"));

        CreateVmRequest zeroCount = validCreateRequest();
        zeroCount.setCount(0);
        assertInvalidParam(() -> vmService.create(zeroCount, "cachecloud-web"));

        CreateVmRequest prePaid = validCreateRequest();
        prePaid.setChargeType("PrePaid");
        assertInvalidParam(() -> vmService.create(prePaid, "cachecloud-web"));

        CreateVmRequest ineligibleSpec = validCreateRequest();
        ineligibleSpec.setInstanceType("dev-1vcpu-2gb");
        assertInvalidParam(() -> vmService.create(ineligibleSpec, "cachecloud-web"));

        CreateVmRequest foreignSubnet = validCreateRequest();
        foreignSubnet.setSubnetId("subnet-other-vpc");
        assertInvalidParam(() -> vmService.create(foreignSubnet, "cachecloud-web"));
    }

    @Test
    public void createCleansUpUnbackedVmRowsOnProviderException() {
        CreateVmRequest req = validCreateRequest();
        req.setCount(2);
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenThrow(new ProviderException("docker", "ImageNotFound", "镜像不存在"));

        try {
            vmService.create(req, "cachecloud-web");
            fail("expected ProviderException");
        } catch (ProviderException ex) {
            assertEquals("ImageNotFound", ex.getProviderErrorCode());
        }

        verify(vmDao).deleteByIds(Arrays.asList(101L, 102L));
        verify(operationDao).updateStatus(eq(501L), eq(OperationService.STATUS_FAILED),
                eq("ImageNotFound"), eq("镜像不存在"), isNull(), any());
    }

    @Test
    public void estimateValidatesWithoutSideEffects() {
        CreateVmRequest req = validCreateRequest();
        req.setCount(2);

        EstimateVmResponse res = vmService.estimate(req);

        assertEquals("dev-2vcpu-4gb", res.getSpec().getInstanceType());
        assertEquals(2, res.getZoneAssignments().size());
        assertEquals("devnet-1", res.getZoneAssignments().get(0).getZoneId());
        verify(vmDao, never()).insert(any(CloudVm.class));
        verify(provider, never()).runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString());
    }

    @Test
    public void powerActionsStartStopRebootFollowOperationEngine() {
        CloudVm vm = existingVm(10L, "cid-10", "STOPPED", "NOT_REGISTERED", 1);
        when(vmDao.selectById(10L)).thenReturn(vm);

        OperationVO startOp = vmService.start(10L, "cachecloud-web");
        assertEquals(OperationService.STATUS_RUNNING, startOp.getStatus());
        verify(provider).startInstance(any(CloudCredential.class), eq("local"), eq("cid-10"));

        vm.setStatus("RUNNING");
        OperationVO stopOp = vmService.stop(10L, false, "cachecloud-web");
        assertEquals(OperationService.STATUS_RUNNING, stopOp.getStatus());
        verify(provider).stopInstance(any(CloudCredential.class), eq("local"), eq("cid-10"), eq(false));

        OperationVO rebootOp = vmService.reboot(10L, true, "cachecloud-web");
        assertEquals(OperationService.STATUS_SUCCESS, rebootOp.getStatus());
        verify(provider).rebootInstance(any(CloudCredential.class), eq("local"), eq("cid-10"), eq(true));
    }

    @Test
    public void deleteRejectsRegisteredWithoutForceAndUnmanagedVms() {
        CloudVm registered = existingVm(11L, "cid-11", "RUNNING", "REGISTERED", 1);
        when(vmDao.selectById(11L)).thenReturn(registered);

        try {
            vmService.delete(11L, false, true, "cachecloud-web");
            fail("expected 409 CONFLICT");
        } catch (CpaException ex) {
            assertEquals(ErrorCode.CONFLICT, ex.getCode());
        }
        verify(provider, never()).deleteInstance(any(CloudCredential.class), anyString(), anyString(), anyBoolean(), anyBoolean());

        // force=true 允许销毁，并将 host_pool_status 置为 REMOVED
        OperationVO forcedOp = vmService.delete(11L, true, true, "cachecloud-web");
        assertEquals(OperationService.STATUS_RUNNING, forcedOp.getStatus());
        verify(provider).deleteInstance(any(CloudCredential.class), eq("local"), eq("cid-11"), eq(true), eq(true));
        verify(vmDao).updateHostPoolStatus(11L, "REMOVED");

        // managed=0 即使 force=true 也拒绝销毁
        CloudVm unmanaged = existingVm(12L, "cid-12", "RUNNING", "NOT_REGISTERED", 0);
        when(vmDao.selectById(12L)).thenReturn(unmanaged);
        try {
            vmService.delete(12L, true, true, "cachecloud-web");
            fail("expected 409 CONFLICT for unmanaged");
        } catch (CpaException ex) {
            assertEquals(ErrorCode.CONFLICT, ex.getCode());
        }
    }

    @Test
    public void deleteForwardsReleaseDisksAndForceToProvider() {
        CloudVm vm = existingVm(13L, "cid-13", "RUNNING", "NOT_REGISTERED", 1);
        when(vmDao.selectById(13L)).thenReturn(vm);

        vmService.delete(13L, true, false, "cachecloud-web");

        // releaseDisks=false 与 force=true 必须透传到云厂商，磁盘才不会被连带删除
        verify(provider).deleteInstance(any(CloudCredential.class), eq("local"), eq("cid-13"), eq(false), eq(true));
    }

    @Test
    public void syncRefreshesExistingAdoptsUnknownAndMarksMissing() {
        CloudVm existingRunning = existingVm(20L, "cid-keep", "STARTING", "NOT_REGISTERED", 1);
        CloudVm missingTerminating = existingVm(21L, "cid-gone-term", "TERMINATING", "NOT_REGISTERED", 1);
        CloudVm missingRunning = existingVm(22L, "cid-gone-run", "RUNNING", "NOT_REGISTERED", 1);
        when(vmDao.selectByCredentialAndRegion(1L, "local"))
                .thenReturn(Arrays.asList(existingRunning, missingTerminating, missingRunning));

        VmInstance instKeep = new VmInstance();
        instKeep.setInstanceId("cid-keep");
        instKeep.setStatus(VmStatus.RUNNING);
        instKeep.setPrivateIp("10.228.0.11");
        instKeep.setZoneId("devnet-1");

        VmInstance instNew = new VmInstance();
        instNew.setInstanceId("cid-adopt");
        instNew.setName("manual-container");
        instNew.setStatus(VmStatus.RUNNING);
        instNew.setPrivateIp("10.228.0.15");
        instNew.setZoneId("devnet-1");
        instNew.setVpcId("vpc-local");
        instNew.setSubnetId("subnet-devnet-1");

        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Arrays.asList(instKeep, instNew));

        SyncVmRequest req = new SyncVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");

        SyncVmResponse res = vmService.sync(req);

        assertEquals(2, res.getSynced());
        assertEquals(1, res.getAdopted());
        assertEquals(1, res.getTerminated());

        ArgumentCaptor<CloudVm> insertCaptor = ArgumentCaptor.forClass(CloudVm.class);
        verify(vmDao).insert(insertCaptor.capture());
        assertEquals(Integer.valueOf(0), insertCaptor.getValue().getManaged());
        assertEquals("cid-adopt", insertCaptor.getValue().getInstanceId());

        verify(vmDao).updateStatusByIds(Collections.singletonList(21L), "TERMINATED", null);
        verify(vmDao).updateStatusByIds(Collections.singletonList(22L), "UNKNOWN", null);
    }

    @Test
    public void updateHostPoolSupportsRegisteredAndRemovedTransitions() {
        CloudVm vm = existingVm(30L, "cid-30", "RUNNING", "NOT_REGISTERED", 1);
        when(vmDao.selectById(30L)).thenReturn(vm);

        VmVO reg = vmService.updateHostPool(30L, "REGISTERED");
        assertEquals("REGISTERED", reg.getHostPoolStatus());
        verify(vmDao).updateHostPoolStatus(30L, "REGISTERED");

        VmVO rem = vmService.updateHostPool(30L, "REMOVED");
        assertEquals("REMOVED", rem.getHostPoolStatus());
        verify(vmDao).updateHostPoolStatus(30L, "REMOVED");

        // REMOVED 且仍 RUNNING 允许重新 REGISTERED
        VmVO rereg = vmService.updateHostPool(30L, "REGISTERED");
        assertEquals("REGISTERED", rereg.getHostPoolStatus());

        assertInvalidParam(() -> vmService.updateHostPool(30L, "INVALID"));

        // TERMINATED 不允许标记为 REGISTERED (409)
        CloudVm terminated = existingVm(31L, "cid-31", "TERMINATED", "REMOVED", 1);
        when(vmDao.selectById(31L)).thenReturn(terminated);
        try {
            vmService.updateHostPool(31L, "REGISTERED");
            fail("expected 409 CONFLICT");
        } catch (CpaException ex) {
            assertEquals(ErrorCode.CONFLICT, ex.getCode());
        }
    }

    @Test
    public void createPartialProviderReturnPreservesResultJsonClearsTargetStatusAndDeletesUnbacked() {
        CreateVmRequest req = validCreateRequest();
        req.setCount(2);
        // 期望创建 2 台，云厂商仅返回 1 台
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-only-1"));

        try {
            vmService.create(req, "cachecloud-web");
            fail("expected ProviderException");
        } catch (ProviderException ex) {
            assertEquals("InstanceCountMismatch", ex.getProviderErrorCode());
        }

        // 保留已创建的 101 并清空其 target_status，删除未回填的 102，并在 operation.result_json 记录保留的 101
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(101L));
        verify(vmDao).deleteByIds(Collections.singletonList(102L));
        ArgumentCaptor<String> resultCaptor = ArgumentCaptor.forClass(String.class);
        verify(operationDao).updateStatus(eq(501L), eq(OperationService.STATUS_FAILED),
                eq("InstanceCountMismatch"), anyString(), resultCaptor.capture(), any());
        assertNotNull(resultCaptor.getValue());
        assertTrue(resultCaptor.getValue().contains("cid-only-1"));
        assertTrue(resultCaptor.getValue().contains("101"));
    }

    @Test
    public void syncWithVpcFilterUpdatesExistingUkInstanceRowInsteadOfInsertingDuplicate() {
        CloudVm existingNullVpc = existingVm(40L, "cid-shared", "RUNNING", "NOT_REGISTERED", 1);
        existingNullVpc.setVpcId(null);
        when(vmDao.selectByCredentialAndRegion(1L, "local"))
                .thenReturn(Collections.singletonList(existingNullVpc));
        when(vmDao.selectByCloudId("docker", "local", "cid-shared")).thenReturn(existingNullVpc);

        VmInstance inst = new VmInstance();
        inst.setInstanceId("cid-shared");
        inst.setVpcId("vpc-local");
        inst.setStatus(VmStatus.RUNNING);
        inst.setPrivateIp("10.228.0.20");
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(inst));

        SyncVmRequest req = new SyncVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setVpcId("vpc-local");

        SyncVmResponse res = vmService.sync(req);

        assertEquals(1, res.getSynced());
        assertEquals(0, res.getAdopted());
        verify(vmDao, never()).insert(any(CloudVm.class));
        verify(vmDao).updateSelective(any(CloudVm.class));
    }

    @Test
    public void createDefaultsSpecWhenNullAndTrimsRegionAndVpc() {
        CreateVmRequest req = validCreateRequest();
        req.setInstanceType(null);
        req.setRegionId("  local  ");
        req.setVpcId("  vpc-local ");
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-trimmed"));

        OperationVO op = vmService.create(req, "cachecloud-web");

        assertEquals("local", op.getRegionId());
        ArgumentCaptor<CloudVm> vmCaptor = ArgumentCaptor.forClass(CloudVm.class);
        verify(vmDao).insert(vmCaptor.capture());
        assertEquals("dev-2vcpu-4gb", vmCaptor.getValue().getInstanceType());
        assertEquals("local", vmCaptor.getValue().getRegionId());
        assertEquals("vpc-local", vmCaptor.getValue().getVpcId());
    }

    @Test
    public void getWithRefreshAndGetByIpCoverHitAndMissingTransitions() {
        CloudVm vm = existingVm(50L, "cid-50", "STARTING", "NOT_REGISTERED", 1);
        when(vmDao.selectById(50L)).thenReturn(vm);

        VmInstance live = new VmInstance();
        live.setInstanceId("cid-50");
        live.setStatus(VmStatus.RUNNING);
        live.setPrivateIp("10.228.0.50");
        when(provider.getInstance(any(CloudCredential.class), eq("local"), eq("cid-50"))).thenReturn(live);

        VmVO refreshed = vmService.get(50L, true);
        assertEquals("RUNNING", refreshed.getStatus());
        assertEquals("10.228.0.50", refreshed.getPrivateIp());

        // 云端消失：TERMINATING -> TERMINATED
        CloudVm terminating = existingVm(51L, "cid-51", "TERMINATING", "NOT_REGISTERED", 1);
        when(vmDao.selectById(51L)).thenReturn(terminating);
        when(provider.getInstance(any(CloudCredential.class), eq("local"), eq("cid-51"))).thenReturn(null);
        assertEquals("TERMINATED", vmService.get(51L, true).getStatus());

        // 云端消失：RUNNING -> UNKNOWN
        CloudVm runningGone = existingVm(52L, "cid-52", "RUNNING", "NOT_REGISTERED", 1);
        when(vmDao.selectById(52L)).thenReturn(runningGone);
        when(provider.getInstance(any(CloudCredential.class), eq("local"), eq("cid-52"))).thenReturn(null);
        assertEquals("UNKNOWN", vmService.get(52L, true).getStatus());

        // getByIp 命中与 404
        vm.setPrivateIp("10.228.0.50");
        when(vmDao.selectByPrivateIp("10.228.0.50")).thenReturn(vm);
        assertEquals(Long.valueOf(50L), vmService.getByIp("10.228.0.50").getId());

        when(vmDao.selectByPrivateIp("10.228.0.99")).thenReturn(null);
        try {
            vmService.getByIp("10.228.0.99");
            fail("expected 404 NOT_FOUND");
        } catch (CpaException ex) {
            assertEquals(ErrorCode.NOT_FOUND, ex.getCode());
        }
    }

    @Test
    public void getWithRefreshReportsTerminatingForVmWhoseDeletionIsInFlight() {
        CloudVm vm = existingVm(60L, "cid-60", "STOPPING", "NOT_REGISTERED", 1);
        vm.setTargetStatus("TERMINATED");
        when(vmDao.selectById(60L)).thenReturn(vm);

        VmInstance live = new VmInstance();
        live.setInstanceId("cid-60");
        live.setStatus(VmStatus.STOPPING);
        when(provider.getInstance(any(CloudCredential.class), eq("local"), eq("cid-60"))).thenReturn(live);

        // 云厂商把「正在销毁」报成 STOPPING，行自身的 target_status 才能消歧
        assertEquals("TERMINATING", vmService.get(60L, true).getStatus());
    }

    @Test
    public void getWithRefreshReportsTerminatedWhenDeletingVmInstanceDisappeared() {
        CloudVm vm = existingVm(61L, "cid-61", "STOPPING", "NOT_REGISTERED", 1);
        vm.setTargetStatus("TERMINATED");
        when(vmDao.selectById(61L)).thenReturn(vm);
        when(provider.getInstance(any(CloudCredential.class), eq("local"), eq("cid-61"))).thenReturn(null);

        // 销毁中的实例从云上消失：应报 TERMINATED，而不是 UNKNOWN
        assertEquals("TERMINATED", vmService.get(61L, true).getStatus());
    }

    private CreateVmRequest validCreateRequest() {
        CreateVmRequest req = new CreateVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setZoneId("devnet-1");
        req.setVpcId("vpc-local");
        req.setSubnetId("subnet-devnet-1");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(1);
        req.setNamePrefix("redis-node-");
        req.setChargeType("PostPaid");
        return req;
    }

    @Test
    public void createWithTwoSubnetsAuthorizesBothSubnetCidrsInSecurityGroup() {
        when(provider.listSubnets(any(CloudCredential.class), eq("local"), eq("vpc-local"), isNull()))
                .thenReturn(Arrays.asList(
                        new Subnet("subnet-a", "vpc-local", "devnet-1", "sub-a", "10.0.1.0/24", 240),
                        new Subnet("subnet-b", "vpc-local", "devnet-2", "sub-b", "10.0.2.0/24", 240)));
        when(metadataService.listInstanceSpecs(1L, "local", "devnet-2")).thenReturn(
                Collections.singletonList(spec("dev-2vcpu-4gb", 2, 4096, "x86_64", true, null)));

        CreateVmRequest req = validCreateRequest();
        req.setCount(2);
        req.setZoneId(null);
        req.setSubnetId(null);
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-a");
        zp.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        zp.setReplicaSubnetIds(Collections.singletonList("subnet-b"));
        zp.setReplicasPerPrimary(1);
        zp.setAffinityMode("STRICT_ROLE_ZONE");
        req.setZonePlan(zp);

        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-primary"))
                .thenReturn(Collections.singletonList("cid-replica"));

        vmService.create(req, "cachecloud-web");

        ArgumentCaptor<SecurityGroupSpec> sgCap = ArgumentCaptor.forClass(SecurityGroupSpec.class);
        verify(provider).ensureSecurityGroup(any(CloudCredential.class), eq("local"), eq("vpc-local"), sgCap.capture());
        // 两个子网都必须放通，否则副本无法与主节点通信，CacheCloud 集群永远不会同步
        assertEquals(Arrays.asList("10.0.1.0/24", "10.0.2.0/24"), sgCap.getValue().getIntraCidrs());
    }

    @Test
    public void createWithZonePlanGroupsRunInstancesByZoneAndRoleAndAttachesTags() {
        CreateVmRequest req = new CreateVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setVpcId("vpc-local");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(2);
        req.setNamePrefix("redis-ha-");
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("devnet-1");
        zp.setPrimarySubnetId("subnet-devnet-1");
        zp.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        zp.setReplicaSubnetIds(Collections.singletonList("subnet-devnet-2"));
        zp.setReplicasPerPrimary(1);
        zp.setAffinityMode("STRICT_ROLE_ZONE");
        req.setZonePlan(zp);

        when(metadataService.listInstanceSpecs(1L, "local", "devnet-2")).thenReturn(
                Collections.singletonList(spec("dev-2vcpu-4gb", 2, 4096, "x86_64", true, null)));
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-primary"))
                .thenReturn(Collections.singletonList("cid-replica"));

        OperationVO op = vmService.create(req, "cachecloud-web");

        assertEquals(2, op.getVmIds().size());
        ArgumentCaptor<RunVmRequest> runCap = ArgumentCaptor.forClass(RunVmRequest.class);
        verify(provider, times(2)).runInstances(any(CloudCredential.class), runCap.capture(), anyString());
        assertEquals("PRIMARY", runCap.getAllValues().get(0).getPlacementRole());
        assertEquals("devnet-1", runCap.getAllValues().get(0).getZoneId());
        assertEquals("primary", runCap.getAllValues().get(0).getTags().get("cpa:role"));
        assertEquals("REPLICA", runCap.getAllValues().get(1).getPlacementRole());
        assertEquals("devnet-2", runCap.getAllValues().get(1).getZoneId());
        assertEquals("replica", runCap.getAllValues().get(1).getTags().get("cpa:role"));
    }

    @Test
    public void multiSubnetInSameZoneProducesDistinctClientTokensWithin64Chars() {
        CreateVmRequest req = new CreateVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setVpcId("vpc-local");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setCount(2);
        req.setNamePrefix("multi-sub-");
        CreateVmRequest.ZoneSubnet zs1 = new CreateVmRequest.ZoneSubnet();
        zs1.setZoneId("devnet-1");
        zs1.setSubnetId("subnet-devnet-1");
        CreateVmRequest.ZoneSubnet zs2 = new CreateVmRequest.ZoneSubnet();
        zs2.setZoneId("devnet-1");
        zs2.setSubnetId("subnet-devnet-1b");
        req.setZoneSubnets(Arrays.asList(zs1, zs2));

        when(provider.listSubnets(any(CloudCredential.class), eq("local"), eq("vpc-local"), isNull()))
                .thenReturn(Arrays.asList(
                        new Subnet("subnet-devnet-1", "vpc-local", "devnet-1", "sub-1a", "10.228.0.0/25", 100),
                        new Subnet("subnet-devnet-1b", "vpc-local", "devnet-1", "sub-1b", "10.228.0.128/25", 100)));
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-sub-1"))
                .thenReturn(Collections.singletonList("cid-sub-2"));

        OperationVO op = vmService.create(req, "cachecloud-web");
        assertEquals(2, op.getVmIds().size());

        ArgumentCaptor<String> tokenCap = ArgumentCaptor.forClass(String.class);
        verify(provider, times(2)).runInstances(any(CloudCredential.class), any(RunVmRequest.class), tokenCap.capture());
        String t1 = tokenCap.getAllValues().get(0);
        String t2 = tokenCap.getAllValues().get(1);
        assertFalse("同可用区不同子网组的 clientToken 不得冲突: " + t1, t1.equals(t2));
        assertTrue(t1.length() <= 64 && t2.length() <= 64);
    }

    @Test
    public void estimateFallsBackToCheapestEligibleWhenSavedAndYamlDefaultsIneligibleAndSurfacesWarnModeWarning() {
        // 构造 warn 模式 NetworkGuard 与返回不合格默认机型的 LaunchSettingService
        CpaProperties warnProps = new CpaProperties();
        warnProps.getNetwork().setEnforceMode("warn");
        warnProps.getNetwork().getHome().setVpcId("vpc-home");
        warnProps.getNetwork().getHome().setRegionId("local");
        warnProps.getVm().getDefaultInstanceType().put("docker", "dev-1vcpu-2gb");
        VmRules warnRules = new VmRules(warnProps.getVm());

        LaunchSettingService ls = mock(LaunchSettingService.class);
        com.sohu.cache.cloud.vm.dto.LaunchSettingVO staleDefault = new com.sohu.cache.cloud.vm.dto.LaunchSettingVO();
        staleDefault.setInstanceType("dev-1vcpu-2gb"); // 低于 min-vcpu 门槛
        when(ls.resolveEffective(1L, "docker", "local", null)).thenReturn(staleDefault);

        NetworkGuard warnGuard = new NetworkGuard(warnProps, null);
        VmService svcWithGuard = new VmService(
                vmDao, credentialService, providerRegistry, metadataService,
                null, null, ls,
                new ZonePlanner(), new LaunchRequestValidator(), new InstanceSpecSelector(), null, warnGuard,
                operationService, bootstrapService, warnRules, warnProps);

        CreateVmRequest req = validCreateRequest();
        req.setInstanceType(null); // 未显式指定机型，应走降级链选中最便宜合规机型

        com.sohu.cache.cloud.vm.dto.EstimateVmResponse est = svcWithGuard.estimate(req);
        assertEquals("dev-2vcpu-4gb", est.getSpec().getInstanceType());
        assertFalse("warn 模式下 estimate 应返回跨 VPC 告警", est.getWarnings().isEmpty());
        assertTrue(est.getWarnings().get(0).contains("vpc-home"));
    }

    @Test
    public void estimateAndCreatePreserveSlotZoneIdForRegionalGcpSubnetAcrossMultipleZones() {
        CloudCredential gcpCred = new CloudCredential();
        gcpCred.setId(9L);
        gcpCred.setProviderCode("gcp");
        gcpCred.setAuthType(CredentialAuthType.AK_SK);
        when(credentialService.loadDto(9L)).thenReturn(gcpCred);
        when(credentialService.loadDtoForWrite(9L)).thenReturn(gcpCred);
        when(providerRegistry.get("gcp")).thenReturn(provider);
        when(provider.code()).thenReturn("gcp");
        when(metadataService.listZones(eq(9L), eq("us-central1"))).thenReturn(Arrays.asList(
                new Zone("us-central1-a", "us-central1-a", "us-central1"),
                new Zone("us-central1-b", "us-central1-b", "us-central1")));
        when(metadataService.listImages(eq(9L), eq("us-central1"), any())).thenReturn(Collections.singletonList(
                new Image("projects/ubuntu-os-cloud/global/images/u22", "u22", "ubuntu", "22.04", "x86_64")));
        InstanceSpec gcpSpec = spec("e2-standard-2", 2, 8192, "x86_64", true, null);
        when(metadataService.listInstanceSpecs(eq(9L), eq("us-central1"), any())).thenReturn(Collections.singletonList(gcpSpec));
        // 区域级子网：zoneId 为空串（模拟 synced cloud_subnet）
        when(provider.listSubnets(any(CloudCredential.class), eq("us-central1"), eq("prod-vpc"), isNull()))
                .thenReturn(Collections.singletonList(new Subnet("sub-central", "prod-vpc", "", "sub-central", "10.128.0.0/20", 4092)));

        CreateVmRequest req = new CreateVmRequest();
        req.setCredentialId(9L);
        req.setRegionId("us-central1");
        req.setVpcId("prod-vpc");
        req.setInstanceType("e2-standard-2");
        req.setImageId("projects/ubuntu-os-cloud/global/images/u22");
        req.setCount(2);
        req.setNamePrefix("gcp-ha-");
        CreateVmRequest.ZonePlan zp = new CreateVmRequest.ZonePlan();
        zp.setPrimaryZoneId("us-central1-a");
        zp.setPrimarySubnetId("sub-central");
        zp.setReplicaZoneIds(Collections.singletonList("us-central1-b"));
        zp.setReplicaSubnetIds(Collections.singletonList("sub-central"));
        zp.setAffinityMode("STRICT_ROLE_ZONE");
        req.setZonePlan(zp);

        com.sohu.cache.cloud.vm.dto.EstimateVmResponse est = vmService.estimate(req);
        assertEquals(2, est.getZoneAssignments().size());
        assertEquals("us-central1-a", est.getZoneAssignments().get(0).getZoneId());
        assertEquals("us-central1-b", est.getZoneAssignments().get(1).getZoneId());

        properties.getBootstrap().setSshPassword("unit-test-gcp-ssh-pass");
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("us-central1-a/gcp-ha-1"))
                .thenReturn(Collections.singletonList("us-central1-b/gcp-ha-2"));

        vmService.create(req, "cachecloud-web");

        ArgumentCaptor<CloudVm> vmCap = ArgumentCaptor.forClass(CloudVm.class);
        verify(vmDao, times(2)).insert(vmCap.capture());
        assertEquals("us-central1-a", vmCap.getAllValues().get(0).getZoneId());
        assertEquals("us-central1-b", vmCap.getAllValues().get(1).getZoneId());

        ArgumentCaptor<RunVmRequest> runCap = ArgumentCaptor.forClass(RunVmRequest.class);
        verify(provider, times(2)).runInstances(any(CloudCredential.class), runCap.capture(), anyString());
        assertEquals("us-central1-a", runCap.getAllValues().get(0).getZoneId());
        assertEquals("us-central1-b", runCap.getAllValues().get(1).getZoneId());
        assertEquals("us-central1-a", runCap.getAllValues().get(0).getTags().get("cpa:zone"));
        assertEquals("us-central1-b", runCap.getAllValues().get(1).getTags().get("cpa:zone"));
        assertNotNull(runCap.getAllValues().get(0).getUserData());
    }

    @Test
    public void createPartialFailureUpdatesSurvivingInstanceStatusToProviderState() {
        CreateVmRequest req = validCreateRequest();
        req.setCount(2);
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-only-1"));
        VmInstance live = new VmInstance();
        live.setInstanceId("cid-only-1");
        live.setStatus(VmStatus.RUNNING);
        when(provider.getInstance(any(CloudCredential.class), eq("local"), eq("cid-only-1"))).thenReturn(live);

        try {
            vmService.create(req, "cachecloud-web");
            fail("expected ProviderException");
        } catch (ProviderException ex) {
            assertEquals("InstanceCountMismatch", ex.getProviderErrorCode());
        }

        verify(vmDao).updateStatusByIds(Collections.singletonList(101L), "RUNNING", null);
    }

    @Test
    public void createPartialFailureMarksSurvivingInstanceUnknownWhenProviderStateUnavailable() {
        CreateVmRequest req = validCreateRequest();
        req.setCount(2);
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-only-1"));

        try {
            vmService.create(req, "cachecloud-web");
            fail("expected ProviderException");
        } catch (ProviderException ex) {
            assertEquals("InstanceCountMismatch", ex.getProviderErrorCode());
        }

        verify(vmDao).updateStatusByIds(Collections.singletonList(101L), "UNKNOWN", null);
    }

    @Test
    public void createWithZoneOnlyRequestUsesDefaultSubnetOfThatZone() {
        LaunchSettingService ls = mock(LaunchSettingService.class);
        LaunchSettingVO eff = new LaunchSettingVO();
        eff.setZoneId("devnet-1");
        eff.setSubnetId("subnet-devnet-1");
        when(ls.resolveEffective(1L, "docker", "local", null)).thenReturn(eff);
        VmService svc = serviceWithLaunchSettings(ls);

        CreateVmRequest req = validCreateRequest();
        req.setZoneId("devnet-1");
        req.setSubnetId(null);
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-zone-only"));

        svc.create(req, "cachecloud-web");

        ArgumentCaptor<RunVmRequest> runCap = ArgumentCaptor.forClass(RunVmRequest.class);
        verify(provider).runInstances(any(CloudCredential.class), runCap.capture(), anyString());
        assertEquals("subnet-devnet-1", runCap.getValue().getSubnetId());
        assertEquals("devnet-1", runCap.getValue().getZoneId());
    }

    @Test
    public void createWithZoneOnlyRequestFailsWhenNoDefaultSubnetMatchesZone() {
        LaunchSettingService ls = mock(LaunchSettingService.class);
        LaunchSettingVO eff = new LaunchSettingVO();
        eff.setZoneId("devnet-1");
        eff.setSubnetId("subnet-devnet-2"); // 属于 devnet-2，与请求可用区不匹配
        when(ls.resolveEffective(1L, "docker", "local", null)).thenReturn(eff);
        VmService svc = serviceWithLaunchSettings(ls);

        CreateVmRequest req = validCreateRequest();
        req.setZoneId("devnet-1");
        req.setSubnetId(null);

        try {
            svc.create(req, "cachecloud-web");
            fail("expected 400 INVALID_PARAM");
        } catch (CpaException ex) {
            assertEquals(ErrorCode.INVALID_PARAM, ex.getCode());
            assertTrue(ex.getMessage().contains("devnet-1"));
        }
        verify(provider, never()).runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString());
    }

    @Test
    public void estimateWarnsWhenConfiguredDefaultInstanceTypeIsUnavailableInTargetZone() {
        LaunchSettingService ls = mock(LaunchSettingService.class);
        LaunchSettingVO eff = new LaunchSettingVO();
        eff.setInstanceType("dev-8vcpu-16gb"); // 目标可用区目录中不存在
        when(ls.resolveEffective(1L, "docker", "local", null)).thenReturn(eff);
        VmService svc = serviceWithLaunchSettings(ls);

        CreateVmRequest req = validCreateRequest();
        req.setInstanceType(null);

        EstimateVmResponse est = svc.estimate(req);

        assertEquals("dev-2vcpu-4gb", est.getSpec().getInstanceType());
        assertTrue("estimate 应给出默认机型不可用的告警: " + est.getWarnings(),
                est.getWarnings().stream().anyMatch(w -> w.contains("dev-8vcpu-16gb") && w.contains("devnet-1")));
    }

    @Test
    public void createRecordsDefaultInstanceTypeFallbackWarningInOperationRequest() {
        LaunchSettingService ls = mock(LaunchSettingService.class);
        LaunchSettingVO eff = new LaunchSettingVO();
        eff.setInstanceType("dev-8vcpu-16gb");
        when(ls.resolveEffective(1L, "docker", "local", null)).thenReturn(eff);
        VmService svc = serviceWithLaunchSettings(ls);

        CreateVmRequest req = validCreateRequest();
        req.setInstanceType(null);
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-warn"));

        svc.create(req, "cachecloud-web");

        ArgumentCaptor<CloudOperation> opCaptor = ArgumentCaptor.forClass(CloudOperation.class);
        verify(operationDao).insert(opCaptor.capture());
        assertTrue("创建操作需记录默认机型降级告警: " + opCaptor.getValue().getRequestJson(),
                opCaptor.getValue().getRequestJson().contains("dev-8vcpu-16gb"));
    }

    @Test
    public void syncRetiresAdoptedInstanceThatVanishedFromProvider() {
        CloudVm adopted = existingVm(60L, "cid-vanished", "RUNNING", "NOT_REGISTERED", 0);
        when(vmDao.selectByCredentialAndRegion(1L, "local")).thenReturn(Collections.singletonList(adopted));
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.<VmInstance>emptyList());

        SyncVmRequest req = new SyncVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");

        SyncVmResponse res = vmService.sync(req);

        verify(vmDao).updateStatusByIds(Collections.singletonList(60L), "TERMINATED", null);
        assertEquals(1, res.getTerminated());
    }

    @Test
    public void syncBindsProviderInstanceToOrphanRowWithoutInstanceId() {
        CloudVm orphan = existingVm(70L, null, "PENDING", "NOT_REGISTERED", 1);
        orphan.setZoneId("devnet-1");
        orphan.setSubnetId("subnet-devnet-1");
        orphan.setPlacementRole("ANY");
        orphan.setInstanceType("dev-2vcpu-4gb");
        when(vmDao.selectByCredentialAndRegion(1L, "local")).thenReturn(Collections.singletonList(orphan));

        VmInstance inst = new VmInstance();
        inst.setInstanceId("cid-orphan");
        inst.setZoneId("devnet-1");
        inst.setSubnetId("subnet-devnet-1");
        inst.setStatus(VmStatus.RUNNING);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(inst));

        SyncVmRequest req = new SyncVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");

        SyncVmResponse res = vmService.sync(req);

        assertEquals(0, res.getAdopted());
        verify(vmDao, never()).insert(any(CloudVm.class));
        ArgumentCaptor<CloudVm> cap = ArgumentCaptor.forClass(CloudVm.class);
        verify(vmDao).updateSelective(cap.capture());
        assertEquals("cid-orphan", cap.getValue().getInstanceId());
    }

    @Test
    public void syncSkipsDbUpdateWhenProviderReportsNoUpdatableField() {
        CloudVm existing = existingVm(80L, "cid-80", "RUNNING", "NOT_REGISTERED", 1);
        when(vmDao.selectByCredentialAndRegion(1L, "local")).thenReturn(Collections.singletonList(existing));

        VmInstance inst = new VmInstance();
        inst.setInstanceId("cid-80"); // 其余字段全部为 null
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(inst));

        SyncVmRequest req = new SyncVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");

        vmService.sync(req);

        verify(vmDao, never()).updateSelective(any(CloudVm.class));
    }

    @Test
    public void syncKeepsProviderReportedInstanceNameOverPredictedName() {
        CloudVm existing = existingVm(90L, "cid-90", "PENDING", "NOT_REGISTERED", 1);
        existing.setInstanceName("redis-node-1");
        when(vmDao.selectByCredentialAndRegion(1L, "local")).thenReturn(Collections.singletonList(existing));

        VmInstance inst = new VmInstance();
        inst.setInstanceId("cid-90");
        inst.setName("redis-node-1-real");
        inst.setStatus(VmStatus.RUNNING);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(inst));

        SyncVmRequest req = new SyncVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");

        vmService.sync(req);

        ArgumentCaptor<CloudVm> cap = ArgumentCaptor.forClass(CloudVm.class);
        verify(vmDao).updateSelective(cap.capture());
        assertEquals("redis-node-1-real", cap.getValue().getInstanceName());
    }

    @Test
    public void createRecordsSecurityGroupFailureOnOperationRow() {
        CreateVmRequest req = validCreateRequest();
        when(provider.ensureSecurityGroup(any(CloudCredential.class), eq("local"), eq("vpc-local"), any(SecurityGroupSpec.class)))
                .thenThrow(new ProviderException("docker", "SecurityGroupDenied", "安全组创建失败"));

        try {
            vmService.create(req, "cachecloud-web");
            fail("expected ProviderException");
        } catch (ProviderException ex) {
            assertEquals("SecurityGroupDenied", ex.getProviderErrorCode());
        }

        verify(operationDao).insert(any(CloudOperation.class));
        verify(operationDao).updateStatus(eq(501L), eq(OperationService.STATUS_FAILED),
                eq("SecurityGroupDenied"), anyString(), isNull(), any());
    }

    @Test
    public void createIgnoresRequestSshModeAndUsesConfiguredBootstrapMode() {
        CloudCredential gcpCred = new CloudCredential();
        gcpCred.setId(9L);
        gcpCred.setProviderCode("gcp");
        gcpCred.setAuthType(CredentialAuthType.AK_SK);
        when(credentialService.loadDto(9L)).thenReturn(gcpCred);
        when(credentialService.loadDtoForWrite(9L)).thenReturn(gcpCred);
        when(providerRegistry.get("gcp")).thenReturn(provider);
        when(metadataService.listZones(eq(9L), eq("us-central1"))).thenReturn(Collections.singletonList(
                new Zone("us-central1-a", "us-central1-a", "us-central1")));
        when(metadataService.listImages(eq(9L), eq("us-central1"), any())).thenReturn(Collections.singletonList(
                new Image("projects/ubuntu-os-cloud/global/images/u22", "u22", "ubuntu", "22.04", "x86_64")));
        when(metadataService.listInstanceSpecs(eq(9L), eq("us-central1"), any())).thenReturn(
                Collections.singletonList(spec("e2-standard-2", 2, 8192, "x86_64", true, null)));
        when(provider.listSubnets(any(CloudCredential.class), eq("us-central1"), eq("prod-vpc"), isNull()))
                .thenReturn(Collections.singletonList(new Subnet("sub-central", "prod-vpc", "", "sub-central", "10.128.0.0/20", 4092)));

        properties.getBootstrap().setSshMode("keypair");
        properties.getBootstrap().setSshPublicKey("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITest ops@host");

        CreateVmRequest req = new CreateVmRequest();
        req.setCredentialId(9L);
        req.setRegionId("us-central1");
        req.setVpcId("prod-vpc");
        req.setZoneId("us-central1-a");
        req.setSubnetId("sub-central");
        req.setInstanceType("e2-standard-2");
        req.setImageId("projects/ubuntu-os-cloud/global/images/u22");
        req.setCount(1);
        req.setNamePrefix("gcp-ssh-");
        req.setSshMode("password"); // 请求试图覆盖运维配置的 keypair 模式

        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("gcp-us-central1-a-1"));

        vmService.create(req, "cachecloud-web");

        ArgumentCaptor<RunVmRequest> runCap = ArgumentCaptor.forClass(RunVmRequest.class);
        verify(provider).runInstances(any(CloudCredential.class), runCap.capture(), anyString());
        String userData = new String(java.util.Base64.getDecoder().decode(runCap.getValue().getUserData()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue("user-data 必须遵循运维配置的 keypair 模式: " + userData, userData.contains("ssh_authorized_keys:"));
        assertFalse("请求不得把共享密码写入 user-data: " + userData, userData.contains("ssh_pwauth: true"));
        assertFalse(userData.contains("chpasswd:"));
    }

    @Test
    public void createStoresDeterministicPerSlotInstanceNameUntilProviderReportsItsOwn() {
        CreateVmRequest req = validCreateRequest();
        req.setCount(2);
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Arrays.asList("cid-name-1", "cid-name-2"));

        vmService.create(req, "cachecloud-web");

        ArgumentCaptor<CloudVm> cap = ArgumentCaptor.forClass(CloudVm.class);
        verify(vmDao, times(2)).insert(cap.capture());
        assertEquals("redis-node-1", cap.getAllValues().get(0).getInstanceName());
        assertEquals("redis-node-2", cap.getAllValues().get(1).getInstanceName());
    }

    @Test
    public void createWithSameIdempotencyKeyProducesSameClientTokenAcrossRequests() {
        CreateVmRequest first = validCreateRequest();
        first.setIdempotencyKey("order-2026-12-03-001");
        CreateVmRequest second = validCreateRequest();
        second.setIdempotencyKey("order-2026-12-03-001");
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-idem-1"));

        vmService.create(first, "cachecloud-web");
        vmService.create(second, "cachecloud-web");

        ArgumentCaptor<String> tokenCap = ArgumentCaptor.forClass(String.class);
        verify(provider, times(2)).runInstances(any(CloudCredential.class), any(RunVmRequest.class), tokenCap.capture());
        List<String> tokens = tokenCap.getAllValues();
        assertEquals("同一幂等键的重复创建必须复用同一个 clientToken", tokens.get(0), tokens.get(1));
        assertTrue("clientToken 长度不得超过 64", tokens.get(0).length() <= 64);
    }

    @Test
    public void createWithDifferentIdempotencyKeysProducesDifferentClientTokens() {
        CreateVmRequest first = validCreateRequest();
        first.setIdempotencyKey("order-A");
        CreateVmRequest second = validCreateRequest();
        second.setIdempotencyKey("order-B");
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-idem-1"));

        vmService.create(first, "cachecloud-web");
        vmService.create(second, "cachecloud-web");

        ArgumentCaptor<String> tokenCap = ArgumentCaptor.forClass(String.class);
        verify(provider, times(2)).runInstances(any(CloudCredential.class), any(RunVmRequest.class), tokenCap.capture());
        List<String> tokens = tokenCap.getAllValues();
        assertFalse("不同幂等键不得得到同一个 clientToken", tokens.get(0).equals(tokens.get(1)));
    }

    @Test
    public void createWithoutIdempotencyKeyKeepsOperationIdBasedClientToken() {
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-idem-1"));

        vmService.create(validCreateRequest(), "cachecloud-web");
        vmService.create(validCreateRequest(), "cachecloud-web");

        ArgumentCaptor<String> tokenCap = ArgumentCaptor.forClass(String.class);
        verify(provider, times(2)).runInstances(any(CloudCredential.class), any(RunVmRequest.class), tokenCap.capture());
        List<String> tokens = tokenCap.getAllValues();
        assertFalse("未提供幂等键时 clientToken 仍按操作 id 派生（每次请求都不同）",
                tokens.get(0).equals(tokens.get(1)));
        assertTrue(tokens.get(0).contains("cpa-op-"));
    }

    @Test
    public void createWithIdempotencyKeyProducesDistinctClientTokensPerLaunchGroup() {
        CreateVmRequest req = validCreateRequest();
        req.setIdempotencyKey("order-A");
        req.setCount(2);
        CreateVmRequest.ZonePlan plan = new CreateVmRequest.ZonePlan();
        plan.setPrimaryZoneId("devnet-1");
        plan.setPrimarySubnetId("subnet-devnet-1");
        plan.setReplicaZoneIds(Arrays.asList("devnet-2"));
        plan.setReplicaSubnetIds(Arrays.asList("subnet-devnet-2"));
        plan.setReplicasPerPrimary(1);
        req.setZonePlan(plan);
        when(metadataService.listInstanceSpecs(1L, "local", "devnet-2")).thenReturn(
                Collections.singletonList(spec("dev-2vcpu-4gb", 2, 4096, "x86_64", true, null)));
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-idem-1"));

        vmService.create(req, "cachecloud-web");

        ArgumentCaptor<String> tokenCap = ArgumentCaptor.forClass(String.class);
        verify(provider, times(2)).runInstances(any(CloudCredential.class), any(RunVmRequest.class), tokenCap.capture());
        List<String> tokens = tokenCap.getAllValues();
        assertFalse("同一幂等键下的不同分组必须得到不同的 clientToken", tokens.get(0).equals(tokens.get(1)));
    }

    @Test
    public void createCarriesImageRootDeviceNameIntoRunRequest() {
        when(metadataService.listImages(eq(1L), eq("local"), isNull()))
                .thenReturn(Collections.singletonList(new Image("cpa-dev-vm:ubuntu-22.04", "ubuntu-22.04",
                        "ubuntu", "22.04", "x86_64", "/dev/xvda")));
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-rootdev"));

        vmService.create(validCreateRequest(), "cachecloud-web");

        ArgumentCaptor<RunVmRequest> runCap = ArgumentCaptor.forClass(RunVmRequest.class);
        verify(provider).runInstances(any(CloudCredential.class), runCap.capture(), anyString());
        assertEquals("镜像的根设备名必须透传给云厂商", "/dev/xvda", runCap.getValue().getRootDeviceName());
    }

    @Test
    public void createLeavesRootDeviceNameEmptyWhenImageDoesNotReportIt() {
        when(metadataService.listImages(eq(1L), eq("local"), isNull()))
                .thenReturn(Collections.singletonList(new Image("cpa-dev-vm:ubuntu-22.04", "ubuntu-22.04",
                        "ubuntu", "22.04", "x86_64")));
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-rootdev"));

        vmService.create(validCreateRequest(), "cachecloud-web");

        ArgumentCaptor<RunVmRequest> runCap = ArgumentCaptor.forClass(RunVmRequest.class);
        verify(provider).runInstances(any(CloudCredential.class), runCap.capture(), anyString());
        assertNull("镜像未上报根设备名时不得臆造", runCap.getValue().getRootDeviceName());
    }

    @Test
    public void createRetryWithSameIdempotencyKeyReusesExistingInstanceRow() {
        CreateVmRequest req = validCreateRequest();
        req.setIdempotencyKey("order-2026-12-03-001");

        // 第一次尝试已经落库的行：同一个 provider/region/instance_id
        CloudVm existing = firstAttemptRow(90L, "cid-1");
        when(vmDao.selectByCloudId("docker", "local", "cid-1")).thenReturn(existing);

        // 云厂商按同一 clientToken 返回同一批实例，回填实例 ID 时撞唯一键
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-1"));
        doThrow(new DuplicateKeyException("Duplicate entry 'docker-local-cid-1' for key 'uk_instance'"))
                .when(vmDao).updateSelective(any(CloudVm.class));

        OperationVO op = vmService.create(req, "cachecloud-web");

        // 重试必须正常完成（202 对应的操作进入 RUNNING），而不是 500
        assertEquals(OperationService.STATUS_RUNNING, op.getStatus());
        // 操作跟踪的是既有行，而不是本次新建的冗余行
        assertEquals("幂等重试必须复用既有行: " + op.getVmIds(), Collections.singletonList(90L), op.getVmIds());
        // 本次新建的冗余 PENDING 行必须删除，否则永远停留在 PENDING 成为孤儿行
        verify(vmDao).deleteByIds(Collections.singletonList(101L));
    }

    @Test
    public void createWithoutIdempotencyKeySurfacesDuplicateInstanceKeyError() {
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-1"));
        doThrow(new DuplicateKeyException("Duplicate entry 'docker-local-cid-1' for key 'uk_instance'"))
                .when(vmDao).updateSelective(any(CloudVm.class));

        try {
            vmService.create(validCreateRequest(), "cachecloud-web");
            fail("没有幂等键时两次不同的创建撞同一实例 ID 必须报错");
        } catch (DuplicateKeyException expected) {
            assertTrue(expected.getMessage().contains("uk_instance"));
        }
        // 冲突行同样不能留下永远停留在 PENDING 的孤儿行
        verify(vmDao).deleteByIds(Collections.singletonList(101L));
    }

    @Test
    public void createWithIdempotencyKeySurfacesDuplicateWhenExistingRowBelongsToAnotherLaunch() {
        CreateVmRequest req = validCreateRequest();
        req.setIdempotencyKey("order-2026-12-03-002");

        // 既有行属于另一次创建（镜像不同）：不能静默合并
        CloudVm other = firstAttemptRow(90L, "cid-1");
        other.setImageId("another-image");
        when(vmDao.selectByCloudId("docker", "local", "cid-1")).thenReturn(other);
        when(provider.runInstances(any(CloudCredential.class), any(RunVmRequest.class), anyString()))
                .thenReturn(Collections.singletonList("cid-1"));
        doThrow(new DuplicateKeyException("Duplicate entry 'docker-local-cid-1' for key 'uk_instance'"))
                .when(vmDao).updateSelective(any(CloudVm.class));

        try {
            vmService.create(req, "cachecloud-web");
            fail("既有行属于另一次创建时必须报错，而不是静默合并");
        } catch (DuplicateKeyException expected) {
            assertTrue(expected.getMessage().contains("uk_instance"));
        }
        // 冲突行同样不能留下永远停留在 PENDING 的孤儿行
        verify(vmDao).deleteByIds(Collections.singletonList(101L));
    }

    /**
     * 构造「第一次尝试」已经落库的行：同一 provider/region/instance_id，状态仍是 PENDING
     */
    private CloudVm firstAttemptRow(Long id, String instanceId) {
        CloudVm vm = existingVm(id, instanceId, "PENDING", "NOT_REGISTERED", 1);
        vm.setCreateOperationId(500L);
        vm.setTargetStatus("RUNNING");
        vm.setImageId("cpa-dev-vm:ubuntu-22.04");
        vm.setInstanceType("dev-2vcpu-4gb");
        vm.setVpcId("vpc-local");
        vm.setSubnetId("subnet-devnet-1");
        return vm;
    }

    private VmService serviceWithLaunchSettings(LaunchSettingService ls) {
        return new VmService(
                vmDao, credentialService, providerRegistry, metadataService,
                null, null, ls,
                new ZonePlanner(), new LaunchRequestValidator(), new InstanceSpecSelector(), null, null,
                operationService, bootstrapService, vmRules, properties);
    }

    private CloudVm existingVm(Long id, String instanceId, String status, String hostPoolStatus, int managed) {
        CloudVm vm = new CloudVm();
        vm.setId(id);
        vm.setCredentialId(1L);
        vm.setProviderCode("docker");
        vm.setRegionId("local");
        vm.setZoneId("devnet-1");
        vm.setInstanceId(instanceId);
        vm.setStatus(status);
        vm.setHostPoolStatus(hostPoolStatus);
        vm.setManaged(managed);
        return vm;
    }

    private InstanceSpec spec(String type, int cpu, int memMb, String arch, boolean eligible, String reason) {
        InstanceSpec s = new InstanceSpec();
        s.setInstanceType(type);
        s.setCpu(cpu);
        s.setMemoryMb(memMb);
        s.setMemoryGb(memMb / 1024);
        s.setArch(arch);
        s.setAvailableInZone(true);
        s.setEligible(eligible);
        s.setIneligibleReason(reason);
        return s;
    }

    private void assertInvalidParam(Runnable r) {
        try {
            r.run();
            fail("expected 400 INVALID_PARAM");
        } catch (CpaException ex) {
            assertEquals(ErrorCode.INVALID_PARAM, ex.getCode());
        }
    }
}
