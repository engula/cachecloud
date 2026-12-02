package com.sohu.cache.web.service.impl;

import com.sohu.cache.configuration.CloudAdaptorProperties;
import com.sohu.cache.constant.MachineInfoEnum;
import com.sohu.cache.dao.MachineRoomDao;
import com.sohu.cache.entity.InstanceInfo;
import com.sohu.cache.entity.MachineInfo;
import com.sohu.cache.entity.MachineMemStatInfo;
import com.sohu.cache.entity.MachineRoom;
import com.sohu.cache.exception.CloudAdaptorException;
import com.sohu.cache.machine.MachineCenter;
import com.sohu.cache.machine.MachineDeployCenter;
import com.sohu.cache.ssh.SSHService;
import com.sohu.cache.ssh.SSHTemplate;
import com.sohu.cache.task.TaskService;
import com.sohu.cache.web.vo.cloud.CloudCredentialVO;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanRequest;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanVO;
import com.sohu.cache.web.vo.cloud.CloudInstanceSpecVO;
import com.sohu.cache.web.vo.cloud.CloudPageResult;
import com.sohu.cache.web.vo.cloud.CloudVmRowVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.EstimateVmResult;
import com.sohu.cache.web.vo.cloud.LaunchSettingVO;
import com.sohu.cache.web.vo.cloud.LaunchSettingsBundleVO;
import com.sohu.cache.web.vo.cloud.ProvisionPreview;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CloudVmServiceImpl 单元测试：覆盖机房映射、MachineInfo 映射、注册/注销保护、预览预检、列表关联与删除钩子
 */
public class CloudVmServiceImplTest {

    private CloudProviderAdaptorClient client;
    private MachineCenter machineCenter;
    private MachineDeployCenter machineDeployCenter;
    private MachineRoomDao machineRoomDao;
    private SSHService sshService;
    private TaskService taskService;
    private CloudAdaptorProperties props;
    private CloudVmServiceImpl service;

    @Before
    public void setUp() {
        client = mock(CloudProviderAdaptorClient.class);
        machineCenter = mock(MachineCenter.class);
        machineDeployCenter = mock(MachineDeployCenter.class);
        machineRoomDao = mock(MachineRoomDao.class);
        sshService = mock(SSHService.class);
        taskService = mock(TaskService.class);

        props = new CloudAdaptorProperties();
        props.setRoomLevel("zone");
        props.setDefaultUseType(0);

        CloudAdaptorProperties.ProviderDefaults dockerDefaults = new CloudAdaptorProperties.ProviderDefaults();
        dockerDefaults.setInstanceType("dev-2vcpu-4gb");
        dockerDefaults.setImageId("cpa-dev-vm:ubuntu-22.04");
        dockerDefaults.setZoneId("devnet-1");
        dockerDefaults.setSystemDiskGb(40);
        dockerDefaults.setDataDiskGb(0);
        props.getDefaults().put("docker", dockerDefaults);

        service = new CloudVmServiceImpl(client, machineCenter, machineDeployCenter,
                machineRoomDao, sshService, taskService, props, new CloudZonePlacementPlanner());
        service.setSshRetryDelayMs(0L);
    }

    @Test
    public void ensureRoomCreatesDockerZoneRoomWithin20CharsAndReusesExisting() {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        when(machineRoomDao.getEffectiveRoom()).thenReturn(Collections.<MachineRoom>emptyList());
        when(machineDeployCenter.addMachineRoom(any(MachineRoom.class))).thenReturn(true);

        MachineRoom created = service.ensureRoom(vm, null);

        assertEquals("docker-devnet-1", created.getName());
        assertTrue(created.getName().length() <= 20);
        assertEquals("本地Docker", created.getOperator());
        verify(machineDeployCenter).addMachineRoom(any(MachineRoom.class));

        // 已存在时直接复用，不重复创建
        when(machineRoomDao.getEffectiveRoom()).thenReturn(Collections.singletonList(created));
        MachineRoom reused = service.ensureRoom(vm, null);
        assertEquals("docker-devnet-1", reused.getName());
    }

    @Test
    public void toMachineInfoMapsFieldsAndRoleCorrectly() {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        vm.setPlacementRole("PRIMARY");
        vm.setOsType("ubuntu");

        MachineInfo info = service.toMachineInfo(vm, "docker-devnet-1", 0);

        assertEquals("10.228.0.11", info.getIp());
        assertEquals("docker-devnet-1", info.getRoom());
        assertEquals(4, info.getMem());
        assertEquals(2, info.getCpu());
        assertEquals(40, info.getDisk());
        assertEquals(1, info.getVirtual());
        assertEquals("", info.getRealIp());
        assertEquals(MachineInfoEnum.TypeEnum.REDIS_NODE.getType(), info.getType());
        assertEquals(MachineInfoEnum.DisTypeEnum.UBUNTU.getType(), info.getDisType());
        assertEquals("devnet-1", info.getRack());
        assertEquals(11, info.getGroupId());
        assertEquals(MachineInfoEnum.AvailableEnum.YES.getValue(), info.getAvailable());
        assertTrue(info.getExtraDesc().contains("vmId=11"));
        assertTrue(info.getExtraDesc().contains("role=PRIMARY"));
        assertTrue(info.getExtraDesc().contains("zone=devnet-1"));
    }

    @Test
    public void registerToHostPoolSucceedsAfterSshCheckAndWritesBackRegistered() throws Exception {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        CloudVmVO updated = sampleVm(11L, "10.228.0.11", "RUNNING");
        updated.setHostPoolStatus("REGISTERED");

        when(client.getVm(11L, true)).thenReturn(vm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(null);
        when(sshService.executeWithResult("10.228.0.11", "ls / | wc -l"))
                .thenReturn(new SSHTemplate.Result(true, "20"));
        when(machineRoomDao.getEffectiveRoom()).thenReturn(Collections.<MachineRoom>emptyList());
        when(machineDeployCenter.addMachineRoom(any(MachineRoom.class))).thenReturn(true);
        when(machineDeployCenter.addMachine(any(MachineInfo.class))).thenReturn(true);
        when(client.updateHostPool(11L, "REGISTERED")).thenReturn(updated);

        CloudVmVO result = service.registerToHostPool(11L, 0);

        assertEquals("REGISTERED", result.getHostPoolStatus());
        ArgumentCaptor<MachineInfo> captor = ArgumentCaptor.forClass(MachineInfo.class);
        verify(machineDeployCenter).addMachine(captor.capture());
        assertEquals("10.228.0.11", captor.getValue().getIp());
        verify(client).updateHostPool(11L, "REGISTERED");
    }

    @Test
    public void registerToHostPoolRejectsOnlineIpOccupiedByAnotherVm() {
        CloudVmVO vm = sampleVm(12L, "10.228.0.11", "RUNNING");
        MachineInfo occupied = new MachineInfo();
        occupied.setIp("10.228.0.11");
        occupied.setAvailable(MachineInfoEnum.AvailableEnum.YES.getValue());
        occupied.setExtraDesc("cloud-provider-adaptor vmId=11 provider=docker");

        when(client.getVm(12L, true)).thenReturn(vm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(occupied);

        try {
            service.registerToHostPool(12L, 0);
            fail("expected 409 conflict");
        } catch (CloudAdaptorException ex) {
            assertEquals(409, ex.getHttpStatus());
            assertEquals("CONFLICT", ex.getCode());
        }
        verify(machineDeployCenter, never()).addMachine(any(MachineInfo.class));
    }

    @Test
    public void registerToHostPoolRejectsWhenSshCheckFails() throws Exception {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        when(client.getVm(11L, true)).thenReturn(vm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(null);
        when(sshService.executeWithResult("10.228.0.11", "ls / | wc -l"))
                .thenReturn(new SSHTemplate.Result(false, "auth fail"));

        try {
            service.registerToHostPool(11L, 0);
            fail("expected SSH conflict");
        } catch (CloudAdaptorException ex) {
            assertEquals(409, ex.getHttpStatus());
            assertTrue(ex.getMessage().contains("SSH"));
        }
        verify(machineDeployCenter, never()).addMachine(any(MachineInfo.class));
    }

    @Test
    public void unregisterBlocksWhenInstancesExistOtherwiseRemovesAndWritesBack() {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        MachineInfo machine = new MachineInfo();
        machine.setIp("10.228.0.11");
        machine.setAvailable(1);

        when(client.getVm(11L, false)).thenReturn(vm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(machine);
        when(machineCenter.getMachineInstanceInfo("10.228.0.11"))
                .thenReturn(Collections.singletonList(new InstanceInfo()));

        try {
            service.unregisterFromHostPool(11L);
            fail("expected conflict while instances exist");
        } catch (CloudAdaptorException ex) {
            assertEquals(409, ex.getHttpStatus());
            assertTrue(ex.getMessage().contains("实例"));
        }
        verify(machineDeployCenter, never()).removeMachine(any(MachineInfo.class));

        // 无实例时允许下线并回写 REMOVED
        when(machineCenter.getMachineInstanceInfo("10.228.0.11")).thenReturn(Collections.<InstanceInfo>emptyList());
        service.unregisterFromHostPool(11L);

        verify(machineDeployCenter).removeMachine(machine);
        verify(client).updateHostPool(11L, "REMOVED");
    }

    @Test
    public void previewEnforcesSameVpcPreCheckAndAppliesYamlDefaults() {
        props.setHomeVpcId("vpc-local");
        props.setHomeRegionId("local");

        CreateCloudVmRequest badReq = new CreateCloudVmRequest();
        badReq.setCredentialId(1L);
        badReq.setRegionId("local");
        badReq.setVpcId("vpc-other");
        badReq.setSubnetId("subnet-other");

        ProvisionPreview badPreview = service.preview(badReq);
        assertFalse(badPreview.getProblems().isEmpty());
        assertTrue(badPreview.getProblems().get(0).contains("vpc-other"));
        verify(client, never()).estimate(any(CreateCloudVmRequest.class));

        // 同 VPC：自动补齐 docker 默认规格与镜像后调用 estimate
        CloudCredentialVO cred = new CloudCredentialVO();
        cred.setId(1L);
        cred.setProviderCode("docker");
        when(client.getCredential(1L)).thenReturn(cred);

        CloudInstanceSpecVO spec = new CloudInstanceSpecVO();
        spec.setInstanceType("dev-2vcpu-4gb");
        EstimateVmResult est = new EstimateVmResult();
        est.setSpec(spec);
        EstimateVmResult.ZoneAssignmentVO za = new EstimateVmResult.ZoneAssignmentVO();
        za.setZoneId("devnet-1");
        za.setSubnetId("subnet-devnet-1");
        est.setZoneAssignments(Collections.singletonList(za));
        when(client.estimate(any(CreateCloudVmRequest.class))).thenReturn(est);

        CreateCloudVmRequest okReq = new CreateCloudVmRequest();
        okReq.setCredentialId(1L);
        okReq.setRegionId("local");
        okReq.setVpcId("vpc-local");
        okReq.setSubnetId("subnet-devnet");

        ProvisionPreview okPreview = service.preview(okReq);
        assertTrue(okPreview.getProblems().isEmpty());
        assertEquals("dev-2vcpu-4gb", okPreview.getSpec().getInstanceType());
        assertEquals("cpa-dev-vm:ubuntu-22.04", okPreview.getImage());
        assertEquals("docker-devnet-1", okPreview.getRoomName());
    }

    @Test
    public void listVmsJoinsMachineInfoAndInstanceCountsByPrivateIp() {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        CloudPageResult<CloudVmVO> page = new CloudPageResult<CloudVmVO>(1L, 1, 20, Collections.singletonList(vm));
        when(client.listVms(eq(1L), eq("local"), any(), any(), any(), any(), any(), eq(1), eq(20))).thenReturn(page);

        MachineInfo mi = new MachineInfo();
        mi.setId(88L);
        mi.setIp("10.228.0.11");
        mi.setAvailable(1);
        mi.setRoom("docker-devnet-1");
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(mi);
        Map<String, Integer> countMap = new HashMap<String, Integer>();
        countMap.put("10.228.0.11", 2);
        when(machineCenter.getMachineInstanceCountMap()).thenReturn(countMap);

        CloudPageResult<CloudVmRowVO> result = service.listVms(1L, "local", null, null, null, null, 1, 20, false);

        assertEquals(1, result.getItems().size());
        CloudVmRowVO row = result.getItems().get(0);
        assertTrue(row.isRegistered());
        assertEquals(Long.valueOf(88L), row.getMachineId());
        assertEquals(2, row.getInstanceCount());
        assertEquals("docker-devnet-1", row.getRoomName());
    }

    @Test
    public void notifyMachineRemovedWritesBackRemovedAndSwallowsErrors() {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        vm.setHostPoolStatus("REGISTERED");
        when(client.getVmByIp("10.228.0.11")).thenReturn(vm);

        service.notifyMachineRemoved("10.228.0.11");

        verify(client).updateHostPool(11L, "REMOVED");

        // 适配器不可达时不得向外抛出异常
        when(client.getVmByIp("10.228.0.99")).thenThrow(new CloudAdaptorException(502, "ADAPTOR_UNREACHABLE", "down"));
        service.notifyMachineRemoved("10.228.0.99");
    }

    @Test
    public void registerToHostPoolRejectsNumericPrefixVmIdCollision() {
        CloudVmVO vm1 = sampleVm(1L, "10.228.0.11", "RUNNING");
        MachineInfo occupiedByVm11 = new MachineInfo();
        occupiedByVm11.setIp("10.228.0.11");
        occupiedByVm11.setAvailable(MachineInfoEnum.AvailableEnum.YES.getValue());
        occupiedByVm11.setExtraDesc("cloud-provider-adaptor vmId=11 provider=docker");

        when(client.getVm(1L, true)).thenReturn(vm1);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(occupiedByVm11);

        try {
            service.registerToHostPool(1L, 0);
            fail("expected 409 CONFLICT on vmId=1 vs vmId=11");
        } catch (CloudAdaptorException ex) {
            assertEquals(409, ex.getHttpStatus());
            assertEquals("CONFLICT", ex.getCode());
        }
        verify(machineDeployCenter, never()).addMachine(any(MachineInfo.class));
    }

    @Test
    public void registerAllowsIdempotentReregisterOfflineReenableAndToleratesWriteBackError() throws Exception {
        CloudVmVO vm = sampleVm(11L, "10.228.0.11", "RUNNING");
        MachineInfo sameVmOnline = new MachineInfo();
        sameVmOnline.setIp("10.228.0.11");
        sameVmOnline.setAvailable(MachineInfoEnum.AvailableEnum.YES.getValue());
        sameVmOnline.setExtraDesc("cloud-provider-adaptor vmId=11 provider=docker");

        when(client.getVm(11L, true)).thenReturn(vm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(sameVmOnline);
        when(sshService.executeWithResult("10.228.0.11", "ls / | wc -l"))
                .thenReturn(new SSHTemplate.Result(true, "20"));
        when(machineRoomDao.getEffectiveRoom()).thenReturn(Collections.<MachineRoom>emptyList());
        when(machineDeployCenter.addMachineRoom(any(MachineRoom.class))).thenReturn(true);
        when(machineDeployCenter.addMachine(any(MachineInfo.class))).thenReturn(true);
        // 回写适配器失败不应阻断已成功入池的返回
        when(client.updateHostPool(11L, "REGISTERED"))
                .thenThrow(new CloudAdaptorException(502, "ADAPTOR_UNREACHABLE", "down"));

        CloudVmVO res = service.registerToHostPool(11L, 0);
        assertEquals("REGISTERED", res.getHostPoolStatus());

        // 已下线的旧行允许新 vmId 复用同 IP
        CloudVmVO newVm = sampleVm(22L, "10.228.0.11", "RUNNING");
        MachineInfo offlineOld = new MachineInfo();
        offlineOld.setIp("10.228.0.11");
        offlineOld.setAvailable(MachineInfoEnum.AvailableEnum.NO.getValue());
        offlineOld.setExtraDesc("cloud-provider-adaptor vmId=11 provider=docker");
        when(client.getVm(22L, true)).thenReturn(newVm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(offlineOld);
        when(client.updateHostPool(22L, "REGISTERED")).thenReturn(newVm);

        service.registerToHostPool(22L, 0);
        verify(client).updateHostPool(22L, "REGISTERED");
    }

    @Test
    public void provisionPreserves409VpcMismatchAndSkipsDefaultZoneOnZonePlan() {
        props.setHomeVpcId("vpc-local");
        props.setHomeRegionId("local");

        CreateCloudVmRequest badReq = new CreateCloudVmRequest();
        badReq.setCredentialId(1L);
        badReq.setRegionId("local");
        badReq.setVpcId("vpc-other");

        try {
            service.provision(badReq);
            fail("expected 409 VPC_MISMATCH");
        } catch (CloudAdaptorException ex) {
            assertEquals(409, ex.getHttpStatus());
            assertEquals("VPC_MISMATCH", ex.getCode());
            assertNotNull(ex.getData());
        }

        // 指定 zonePlan 时不注入单区默认 zoneId
        CloudCredentialVO cred = new CloudCredentialVO();
        cred.setId(1L);
        cred.setProviderCode("docker");
        when(client.getCredential(1L)).thenReturn(cred);
        when(client.estimate(any(CreateCloudVmRequest.class))).thenReturn(new EstimateVmResult());

        CreateCloudVmRequest zpReq = new CreateCloudVmRequest();
        zpReq.setCredentialId(1L);
        zpReq.setRegionId("local");
        zpReq.setVpcId("vpc-local");
        zpReq.setZonePlan(new CreateCloudVmRequest.ZonePlan());
        service.preview(zpReq);
        assertEquals(null, zpReq.getZoneId());
    }

    @Test
    public void planDeployRejectsNullRequestAndLoadsSentinelHostsDespiteDataUseType() {
        try {
            service.planDeploy(null);
            fail("expected 400 INVALID_PARAM");
        } catch (CloudAdaptorException ex) {
            assertEquals(400, ex.getHttpStatus());
        }

        MachineMemStatInfo p = memStat("10.228.0.11", "devnet-1", 4096, 4, 0, 0);
        MachineMemStatInfo r = memStat("10.228.0.12", "devnet-2", 4096, 4, 0, 0);
        MachineMemStatInfo s1 = memStat("10.228.0.21", "devnet-1", 2048, 2, 0, 3);
        MachineMemStatInfo s2 = memStat("10.228.0.22", "devnet-2", 2048, 2, 0, 3);
        MachineMemStatInfo s3 = memStat("10.228.0.23", "devnet-3", 2048, 2, 0, 3);

        // 哨兵拓扑含 sentinelZoneIds 时，查询 machineCenter 的 useType 应为 null，避免 SQL 筛掉 use_type=3 的哨兵宿主机
        when(machineCenter.getMachineInfoAndUsedInfo(eq(null), eq(MachineInfoEnum.TypeEnum.REDIS_NODE.getType()),
                eq(null), eq(null), eq(null))).thenReturn(Arrays.asList(p, r, s1, s2, s3));
        mockMachineRole("10.228.0.11", "role=PRIMARY");
        mockMachineRole("10.228.0.12", "role=REPLICA");
        mockMachineRole("10.228.0.21", "role=SENTINEL");
        mockMachineRole("10.228.0.22", "role=SENTINEL");
        mockMachineRole("10.228.0.23", "role=SENTINEL");

        CloudDeployPlanRequest req = new CloudDeployPlanRequest();
        req.setTopology("SENTINEL");
        req.setUseType(0);
        req.setReplicasPerShard(1);
        req.setPrimaryZoneId("devnet-1");
        req.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        req.setSentinelZoneIds(Arrays.asList("devnet-1", "devnet-2", "devnet-3"));
        req.setAffinityMode("STRICT_ROLE_ZONE");
        req.setMemGbPerInstance(1);

        CloudDeployPlanVO plan = service.planDeploy(req);
        assertTrue(plan.getShortfalls().isEmpty());
        assertEquals(4, plan.getDeployInfoList().size()); // 1 对主从 + 3 个哨兵
    }

    @Test
    public void previewAppliesSavedZonePlanAndDoesNotOverwriteSubnetAcrossZones() {
        CloudCredentialVO cred = new CloudCredentialVO();
        cred.setId(1L);
        cred.setProviderCode("docker");
        when(client.getCredential(1L)).thenReturn(cred);

        // 场景 1：保存的 launch-settings 包含 zonePlan 且请求未显式指定可用区 -> 复制 zonePlan，不注入 YAML zoneId
        LaunchSettingVO effWithPlan = new LaunchSettingVO();
        effWithPlan.setInstanceType("dev-2vcpu-4gb");
        effWithPlan.setImageId("cpa-dev-vm:ubuntu-22.04");
        CreateCloudVmRequest.ZonePlan savedPlan = new CreateCloudVmRequest.ZonePlan();
        savedPlan.setPrimaryZoneId("devnet-1");
        savedPlan.setPrimarySubnetId("subnet-devnet-1");
        savedPlan.setReplicaZoneIds(Collections.singletonList("devnet-2"));
        savedPlan.setReplicaSubnetIds(Collections.singletonList("subnet-devnet-2"));
        effWithPlan.setZonePlan(savedPlan);
        LaunchSettingsBundleVO bundle1 = new LaunchSettingsBundleVO();
        bundle1.setEffective(effWithPlan);
        when(client.getLaunchSettings(1L, "local", "DEFAULT")).thenReturn(bundle1);

        EstimateVmResult est = new EstimateVmResult();
        est.setSpec(new CloudInstanceSpecVO());
        when(client.estimate(any(CreateCloudVmRequest.class))).thenReturn(est);

        CreateCloudVmRequest req1 = new CreateCloudVmRequest();
        req1.setCredentialId(1L);
        req1.setRegionId("local");
        req1.setVpcId("vpc-local");
        service.preview(req1);

        ArgumentCaptor<CreateCloudVmRequest> cap1 = ArgumentCaptor.forClass(CreateCloudVmRequest.class);
        verify(client).estimate(cap1.capture());
        assertNotNull("应继承保存的 zonePlan", cap1.getValue().getZonePlan());
        assertEquals("devnet-1", cap1.getValue().getZonePlan().getPrimaryZoneId());
        assertEquals(null, cap1.getValue().getZoneId());

        // 场景 2：调用方显式指定 zoneId=devnet-2 但未传 subnetId -> 不得填入 devnet-1 的默认 subnetId
        LaunchSettingVO effSingle = new LaunchSettingVO();
        effSingle.setZoneId("devnet-1");
        effSingle.setSubnetId("subnet-devnet-1");
        LaunchSettingsBundleVO bundle2 = new LaunchSettingsBundleVO();
        bundle2.setEffective(effSingle);
        when(client.getLaunchSettings(1L, "local", "DEFAULT")).thenReturn(bundle2);

        CreateCloudVmRequest req2 = new CreateCloudVmRequest();
        req2.setCredentialId(1L);
        req2.setRegionId("local");
        req2.setVpcId("vpc-local");
        req2.setZoneId("devnet-2");
        service.preview(req2);

        ArgumentCaptor<CreateCloudVmRequest> cap2 = ArgumentCaptor.forClass(CreateCloudVmRequest.class);
        verify(client, org.mockito.Mockito.times(2)).estimate(cap2.capture());
        assertEquals("devnet-2", cap2.getAllValues().get(1).getZoneId());
        assertEquals(null, cap2.getAllValues().get(1).getSubnetId());
    }

    private MachineMemStatInfo memStat(String ip, String rack, long freeMemMb, int cpu, int instNum, int useType) {
        MachineMemStatInfo st = new MachineMemStatInfo();
        st.setIp(ip);
        st.setRack(rack);
        st.setMem((int) (freeMemMb / 1024L));
        st.setCpu(cpu);
        st.setInstanceNum(instNum);
        st.setUseType(useType);
        return st;
    }

    private void mockMachineRole(String ip, String extraDesc) {
        MachineInfo mi = new MachineInfo();
        mi.setIp(ip);
        mi.setExtraDesc(extraDesc);
        when(machineCenter.getMachineInfoByIp(ip)).thenReturn(mi);
    }

    private CloudVmVO sampleVm(Long id, String ip, String status) {
        CloudVmVO vm = new CloudVmVO();
        vm.setId(id);
        vm.setCredentialId(1L);
        vm.setProviderCode("docker");
        vm.setRegionId("local");
        vm.setZoneId("devnet-1");
        vm.setInstanceId("cid-" + id);
        vm.setInstanceName("cpa-vm-" + id);
        vm.setInstanceType("dev-2vcpu-4gb");
        vm.setPrivateIp(ip);
        vm.setStatus(status);
        vm.setCpu(2);
        vm.setMemoryGb(4);
        vm.setDiskGb(40);
        vm.setOsType("ubuntu");
        vm.setPlacementRole("ANY");
        vm.setHostPoolStatus("NOT_REGISTERED");
        vm.setManaged(1);
        return vm;
    }
}
