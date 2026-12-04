package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.network.NetworkResourceStatus;
import com.sohu.cache.cloud.network.dao.CloudSubnetDao;
import com.sohu.cache.cloud.network.dao.CloudVpcDao;
import com.sohu.cache.cloud.network.entity.CloudSubnet;
import com.sohu.cache.cloud.network.entity.CloudVpc;
import com.sohu.cache.cloud.operation.dao.CloudOperationDao;
import com.sohu.cache.cloud.operation.entity.CloudOperation;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.vm.SshProbe;
import com.sohu.cache.cloud.vm.dao.CloudVmDao;
import com.sohu.cache.cloud.vm.entity.CloudVm;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * OperationPoller 单元测试：覆盖批量创建+SSH探活、启停/删除、分组单次查询、限流跳过、超时与凭证过期
 */
public class OperationPollerTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-01T12:00:00Z");

    private CloudOperationDao operationDao;
    private OperationService operationService;
    private CloudVmDao vmDao;
    private CloudVpcDao vpcDao;
    private CloudSubnetDao subnetDao;
    private CredentialService credentialService;
    private CloudProviderRegistry providerRegistry;
    private CloudProvider provider;
    private SshProbe sshProbe;
    private CpaProperties properties;
    private MutableClock clock;
    private OperationPoller poller;

    @Before
    public void setUp() {
        operationDao = mock(CloudOperationDao.class);
        operationService = mock(OperationService.class);
        vmDao = mock(CloudVmDao.class);
        vpcDao = mock(CloudVpcDao.class);
        subnetDao = mock(CloudSubnetDao.class);
        credentialService = mock(CredentialService.class);
        providerRegistry = mock(CloudProviderRegistry.class);
        provider = mock(CloudProvider.class);
        sshProbe = mock(SshProbe.class);
        properties = new CpaProperties();
        properties.getOperation().setTimeoutMinutes(30);
        properties.getOperation().setSshProbeTimeoutMinutes(5);
        properties.getOperation().setSshProbeEnabled(true);
        clock = new MutableClock(BASE_TIME);

        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");
        cred.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        when(credentialService.loadDto(1L)).thenReturn(cred);
        when(providerRegistry.get("docker")).thenReturn(provider);

        poller = new OperationPoller(operationDao, operationService, vmDao, vpcDao, subnetDao,
                credentialService, providerRegistry, sshProbe, properties, clock);
    }

    @Test
    public void batchCreateCompletesOnlyWhenEveryVmRunningAndSshOpen() {
        CloudOperation op = runningOp(100L, OperationAction.CREATE_VM, null);
        CloudVm vm1 = vmRow(11L, "c-1", "PENDING", "RUNNING", 100L);
        CloudVm vm2 = vmRow(12L, "c-2", "PENDING", "RUNNING", 100L);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCreateOperationId(100L)).thenReturn(Arrays.asList(vm1, vm2));

        // 第 1 次轮询：仅 1 台 RUNNING，另 1 台 STARTING -> 不完成，touch
        VmInstance inst1 = providerVm("c-1", "10.228.0.11", VmStatus.RUNNING);
        VmInstance inst2Starting = providerVm("c-2", "10.228.0.12", VmStatus.STARTING);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Arrays.asList(inst1, inst2Starting));

        poller.pollOnce();

        verify(operationService, never()).markSuccess(anyLong(), any());
        verify(operationService).touch(100L);
        verify(sshProbe, never()).isOpen(anyString(), anyString(), anyInt(), anyInt());

        // 第 2 次轮询：2 台都 RUNNING，但 vm2 SSH 尚未就绪 -> 不完成
        VmInstance inst2Running = providerVm("c-2", "10.228.0.12", VmStatus.RUNNING);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Arrays.asList(inst1, inst2Running));
        when(sshProbe.isOpen(eq("docker"), eq("10.228.0.11"), eq(22), anyInt())).thenReturn(true);
        when(sshProbe.isOpen(eq("docker"), eq("10.228.0.12"), eq(22), anyInt())).thenReturn(false);

        poller.pollOnce();

        verify(operationService, never()).markSuccess(anyLong(), any());

        // 第 3 次轮询：2 台都 RUNNING 且 SSH 均可连通 -> SUCCESS 并清理 target_status
        when(sshProbe.isOpen(eq("docker"), eq("10.228.0.12"), eq(22), anyInt())).thenReturn(true);

        poller.pollOnce();

        verify(operationService).markSuccess(eq(100L), isNull());
        verify(vmDao).clearTargetStatusByIds(Arrays.asList(11L, 12L));
    }

    @Test
    public void createSkipsSshProbeWhenDisabled() {
        properties.getOperation().setSshProbeEnabled(false);
        CloudOperation op = runningOp(101L, OperationAction.CREATE_VM, "c-1");
        CloudVm vm1 = vmRow(11L, "c-1", "PENDING", "RUNNING", 101L);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCreateOperationId(101L)).thenReturn(Collections.singletonList(vm1));
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-1", "10.228.0.11", VmStatus.RUNNING)));

        poller.pollOnce();

        verify(sshProbe, never()).isOpen(anyString(), anyString(), anyInt(), anyInt());
        verify(operationService).markSuccess(eq(101L), isNull());
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(11L));
    }

    @Test
    public void sshProbeTimeoutMarksOperationFailed() {
        CloudOperation op = runningOp(102L, OperationAction.CREATE_VM, "c-1");
        CloudVm vm1 = vmRow(11L, "c-1", "PENDING", "RUNNING", 102L);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCreateOperationId(102L)).thenReturn(Collections.singletonList(vm1));
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-1", "10.228.0.11", VmStatus.RUNNING)));
        when(sshProbe.isOpen(eq("docker"), eq("10.228.0.11"), eq(22), anyInt())).thenReturn(false);

        // 首次进入 SSH 探活：记录起始时间
        poller.pollOnce();
        verify(operationService, never()).markFailed(anyLong(), anyString(), anyString(), any());

        // 推进 5 分钟：超过 ssh-probe-timeout-minutes
        clock.advanceSeconds(300);
        poller.pollOnce();

        verify(operationService).markFailed(eq(102L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(11L));
    }

    @Test
    public void groupsSameCredentialAndRegionIntoSingleListInstancesCall() {
        CloudOperation opStart = runningOp(201L, OperationAction.START_VM, "c-1");
        CloudOperation opStop = runningOp(202L, OperationAction.STOP_VM, "c-2");
        CloudVm vm1 = vmRow(21L, "c-1", "STARTING", "RUNNING", null);
        CloudVm vm2 = vmRow(22L, "c-2", "STOPPING", "STOPPED", null);

        when(operationDao.selectRunning(50)).thenReturn(Arrays.asList(opStart, opStop));
        when(vmDao.selectByCloudId("docker", "local", "c-1")).thenReturn(vm1);
        when(vmDao.selectByCloudId("docker", "local", "c-2")).thenReturn(vm2);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Arrays.asList(
                        providerVm("c-1", "10.228.0.11", VmStatus.RUNNING),
                        providerVm("c-2", "10.228.0.12", VmStatus.STOPPED)
                ));

        poller.pollOnce();

        ArgumentCaptor<VmFilter> filterCaptor = ArgumentCaptor.forClass(VmFilter.class);
        verify(provider, times(1)).listInstances(any(CloudCredential.class), eq("local"), filterCaptor.capture());
        assertTrue(filterCaptor.getValue().getInstanceIds().containsAll(Arrays.asList("c-1", "c-2")));
        verify(operationService).markSuccess(eq(201L), isNull());
        verify(operationService).markSuccess(eq(202L), isNull());
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(21L));
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(22L));
    }

    @Test
    public void passesDeleteActionToProviderFilterSoDeletingVmIsNotReportedAsStopping() {
        CloudOperation opDel = runningOp(302L, OperationAction.DELETE_VM, "c-del");
        CloudVm vm = vmRow(32L, "c-del", "TERMINATING", "TERMINATED", null);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(opDel));
        when(vmDao.selectByCloudId("docker", "local", "c-del")).thenReturn(vm);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-del", "10.228.0.11", VmStatus.STOPPING)));

        poller.pollOnce();

        ArgumentCaptor<VmFilter> filterCaptor = ArgumentCaptor.forClass(VmFilter.class);
        verify(provider, times(1)).listInstances(any(CloudCredential.class), eq("local"), filterCaptor.capture());
        // 动作上下文必须传给云厂商，否则删除中的实例会被映射成 STOPPING 而不是 TERMINATING
        assertEquals(OperationAction.DELETE_VM, filterCaptor.getValue().getAction());
    }

    @Test
    public void deleteCompletesWhenProviderInstanceGone() {
        CloudOperation opDel = runningOp(301L, OperationAction.DELETE_VM, "c-del");
        CloudVm vm = vmRow(31L, "c-del", "TERMINATING", "TERMINATED", null);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(opDel));
        when(vmDao.selectByCloudId("docker", "local", "c-del")).thenReturn(vm);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.emptyList());

        poller.pollOnce();

        verify(vmDao).updateStatusByIds(Collections.singletonList(31L), "TERMINATED", null);
        verify(operationService).markSuccess(eq(301L), isNull());
    }

    @Test
    public void throttlingProviderErrorTouchesGroupSoItDoesNotMonopolizeBatch() {
        CloudOperation op = runningOp(401L, OperationAction.START_VM, "c-1");
        CloudVm vm = vmRow(41L, "c-1", "STARTING", "RUNNING", null);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCloudId("docker", "local", "c-1")).thenReturn(vm);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenThrow(new ProviderException("docker", "Throttling", "请求过于频繁", "req-throttle", true));

        poller.pollOnce();

        verify(operationService, never()).markFailed(anyLong(), anyString(), anyString(), any());
        verify(operationService, never()).markSuccess(anyLong(), any());
        // 限流跳过的分组必须刷新 update_time，否则它会一直占据批次头部饿死其他操作
        verify(operationService).touch(401L);
    }

    @Test
    public void operationExceedingTimeoutMinutesMarksFailed() {
        CloudOperation op = runningOp(501L, OperationAction.START_VM, "c-1");
        op.setCreateTime(Date.from(BASE_TIME.minusSeconds(31 * 60)));
        CloudVm vm = vmRow(51L, "c-1", "STARTING", "RUNNING", null);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCloudId("docker", "local", "c-1")).thenReturn(vm);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-1", "10.228.0.11", VmStatus.STARTING)));

        poller.pollOnce();

        verify(operationService).markFailed(eq(501L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(51L));
    }

    @Test
    public void timeoutErrorCodeIsNotAnErrorCodeEnumName() {
        assertThat(OperationErrorCode.TIMEOUT).isEqualTo("TIMEOUT");
        assertThat(Arrays.stream(ErrorCode.values()).map(Enum::name).toArray(String[]::new))
                .doesNotContain(OperationErrorCode.TIMEOUT);
    }

    @Test
    public void expiredStsCredentialFailsRunningOperations() {
        CloudCredential expired = new CloudCredential();
        expired.setId(2L);
        expired.setProviderCode("docker");
        expired.setAuthType(CredentialAuthType.STS_TOKEN);
        expired.setTokenExpiration(Date.from(BASE_TIME.minusSeconds(60)));
        when(credentialService.loadDto(2L)).thenReturn(expired);

        CloudOperation op = runningOp(601L, OperationAction.START_VM, "c-1");
        op.setCredentialId(2L);
        CloudVm vm = vmRow(61L, "c-1", "STARTING", "RUNNING", null);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCloudId("docker", "local", "c-1")).thenReturn(vm);

        poller.pollOnce();

        verify(provider, never()).listInstances(any(CloudCredential.class), anyString(), any(VmFilter.class));
        verify(operationService).markFailed(eq(601L), eq("CREDENTIAL_EXPIRED"), anyString(), isNull());
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(61L));
    }

    @Test
    public void batchCreateDoesNotCompleteWhenRunningVmVanishesMidBatch() {
        properties.getOperation().setSshProbeEnabled(false);
        CloudOperation op = runningOp(701L, OperationAction.CREATE_VM, null);
        // vm1 之前轮询已写入 DB 状态 RUNNING，但本轮已从云端消失
        CloudVm vm1 = vmRow(71L, "c-vanished", "RUNNING", "RUNNING", 701L);
        vm1.setPrivateIp("10.228.0.11");
        CloudVm vm2 = vmRow(72L, "c-alive", "STARTING", "RUNNING", 701L);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCreateOperationId(701L)).thenReturn(Arrays.asList(vm1, vm2));
        // 云端本轮仅返回 vm2，vm1 已消失
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-alive", "10.228.0.12", VmStatus.RUNNING)));

        poller.pollOnce();

        verify(operationService, never()).markSuccess(eq(701L), any());
        verify(operationService).touch(701L);
    }

    @Test
    public void failingGroupDoesNotStarveHealthyGroupInSameTick() {
        CloudOperation brokenOp = runningOp(801L, OperationAction.START_VM, "c-broken");
        brokenOp.setCredentialId(99L);
        brokenOp.setProviderCode("missing-provider");

        CloudOperation healthyOp = runningOp(802L, OperationAction.START_VM, "c-ok");
        CloudVm healthyVm = vmRow(82L, "c-ok", "STARTING", "RUNNING", null);

        CloudCredential cred99 = new CloudCredential();
        cred99.setId(99L);
        cred99.setProviderCode("missing-provider");
        cred99.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        when(credentialService.loadDto(99L)).thenReturn(cred99);
        when(providerRegistry.get("missing-provider"))
                .thenThrow(new com.sohu.cache.cloud.common.CpaException(
                        com.sohu.cache.cloud.common.ErrorCode.INVALID_PARAM, "厂商未启用"));

        when(operationDao.selectRunning(50)).thenReturn(Arrays.asList(brokenOp, healthyOp));
        when(vmDao.selectByCloudId("docker", "local", "c-ok")).thenReturn(healthyVm);
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-ok", "10.228.0.12", VmStatus.RUNNING)));

        poller.pollOnce();

        verify(operationService).markFailed(eq(801L), eq("INVALID_PARAM"), anyString(), isNull());
        verify(operationService).markSuccess(eq(802L), isNull());
    }

    @Test
    public void prunesStaleSshProbeEntriesWhenOperationLeavesRunningSet() {
        CloudOperation op = runningOp(901L, OperationAction.CREATE_VM, "c-1");
        CloudVm vm1 = vmRow(91L, "c-1", "PENDING", "RUNNING", 901L);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCreateOperationId(901L)).thenReturn(Collections.singletonList(vm1));
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-1", "10.228.0.11", VmStatus.RUNNING)));
        when(sshProbe.isOpen(eq("docker"), eq("10.228.0.11"), eq(22), anyInt())).thenReturn(false);

        // 第 1 次记录 SSH 探测起点
        poller.pollOnce();

        // 操作在外部结束（不再出现在 selectRunning），触发清理
        when(operationDao.selectRunning(50)).thenReturn(Collections.<CloudOperation>emptyList());
        poller.pollOnce();

        // 若之后同一 opId 重新出现，探测起点应被重置（推进 299 秒不超时）
        clock.advanceSeconds(400);
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        poller.pollOnce();
        verify(operationService, never()).markFailed(eq(901L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
    }

    @Test
    public void vpcCreateAndDeletePollAndThrottleSkipTick() {
        CloudOperation opCreate = runningOp(1001L, OperationAction.CREATE_VPC, "vpc-new");
        CloudOperation opDelete = runningOp(1002L, OperationAction.DELETE_VPC, "vpc-old");
        when(operationDao.selectRunning(50)).thenReturn(Arrays.asList(opCreate, opDelete));

        // 1. 限流时跳过本轮厂商调用，但必须刷新本组 update_time，且不判失败
        when(provider.listVpcs(any(CloudCredential.class), eq("local"), isNull()))
                .thenThrow(new ProviderException("docker", "Throttling", "限流", "req-v1", true));
        poller.pollOnce();
        verify(operationService, never()).markFailed(anyLong(), anyString(), anyString(), any());
        verify(operationService).touch(1001L);
        verify(operationService).touch(1002L);

        // 2. 正常返回：vpc-new 已 Available，vpc-old 已消失
        Vpc liveNew = new Vpc();
        liveNew.setVpcId("vpc-new");
        liveNew.setStatus("Available");
        when(provider.listVpcs(any(CloudCredential.class), eq("local"), isNull()))
                .thenReturn(Collections.singletonList(liveNew));

        CloudVpc rowNew = new CloudVpc();
        rowNew.setId(51L);
        CloudVpc rowOld = new CloudVpc();
        rowOld.setId(52L);
        when(vpcDao.selectByCloudId("docker", "local", "vpc-new")).thenReturn(rowNew);
        when(vpcDao.selectByCloudId("docker", "local", "vpc-old")).thenReturn(rowOld);

        poller.pollOnce();

        verify(vpcDao).updateStatus(51L, "Available");
        verify(operationService).markSuccess(eq(1001L), isNull());
        verify(vpcDao).deleteById(52L);
        verify(operationService).markSuccess(eq(1002L), isNull());
    }

    @Test
    public void subnetCreateAndDeletePollAndThrottleSkipTick() {
        CloudOperation opCreate = runningOp(1101L, OperationAction.CREATE_SUBNET, "subnet-new");
        CloudOperation opDelete = runningOp(1102L, OperationAction.DELETE_SUBNET, "subnet-old");
        when(operationDao.selectRunning(50)).thenReturn(Arrays.asList(opCreate, opDelete));

        // 1. 限流跳过本轮
        when(provider.listSubnets(any(CloudCredential.class), eq("local"), isNull(), isNull()))
                .thenThrow(new ProviderException("docker", "RequestLimitExceeded", "限流", "req-s1", true));
        poller.pollOnce();
        verify(operationService, never()).markFailed(anyLong(), anyString(), anyString(), any());
        verify(operationService).touch(1101L);
        verify(operationService).touch(1102L);

        // 2. 正常完成创建与删除
        Subnet liveNew = new Subnet();
        liveNew.setSubnetId("subnet-new");
        when(provider.listSubnets(any(CloudCredential.class), eq("local"), isNull(), isNull()))
                .thenReturn(Collections.singletonList(liveNew));

        CloudSubnet rowNew = new CloudSubnet();
        rowNew.setId(61L);
        CloudSubnet rowOld = new CloudSubnet();
        rowOld.setId(62L);
        when(subnetDao.selectByCloudId("docker", "local", "subnet-new")).thenReturn(rowNew);
        when(subnetDao.selectByCloudId("docker", "local", "subnet-old")).thenReturn(rowOld);

        poller.pollOnce();

        verify(subnetDao).updateStatus(61L, "Available");
        verify(operationService).markSuccess(eq(1101L), isNull());
        verify(subnetDao).deleteById(62L);
        verify(operationService).markSuccess(eq(1102L), isNull());
    }

    @Test
    public void deleteVpcFailsAndKeepsVpcRowWhenSubnetsStillReferenceIt() {
        CloudOperation op = runningOp(1201L, OperationAction.DELETE_VPC, "vpc-old");
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(provider.listVpcs(any(CloudCredential.class), eq("local"), isNull()))
                .thenReturn(Collections.<Vpc>emptyList());

        CloudVpc row = new CloudVpc();
        row.setId(52L);
        when(vpcDao.selectByCloudId("docker", "local", "vpc-old")).thenReturn(row);
        // 删除窗口内新建的子网仍指向该 VPC
        when(subnetDao.countByVpc("docker", "local", "vpc-old")).thenReturn(2L);

        poller.pollOnce();

        verify(operationService).markFailed(eq(1201L), eq("CONFLICT"), anyString(), isNull());
        verify(vpcDao, never()).deleteById(any());
    }

    @Test
    public void deleteSubnetFailsAndKeepsSubnetRowWhenVmsStillAttached() {
        CloudOperation op = runningOp(1202L, OperationAction.DELETE_SUBNET, "subnet-old");
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(provider.listSubnets(any(CloudCredential.class), eq("local"), isNull(), isNull()))
                .thenReturn(Collections.<Subnet>emptyList());

        CloudSubnet row = new CloudSubnet();
        row.setId(62L);
        when(subnetDao.selectByCloudId("docker", "local", "subnet-old")).thenReturn(row);
        when(vmDao.countActiveBySubnet("docker", "local", "subnet-old")).thenReturn(1L);

        poller.pollOnce();

        verify(operationService).markFailed(eq(1202L), eq("CONFLICT"), anyString(), isNull());
        verify(subnetDao, never()).deleteById(any());
    }

    @Test
    public void reapsStalePendingOperationAsFailed() {
        CloudOperation stale = pendingOp(1601L, OperationAction.CREATE_VPC, "vpc-pending");
        stale.setCreateTime(Date.from(BASE_TIME.minusSeconds(31 * 60)));
        when(operationDao.selectStalePending(anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(stale));

        poller.pollOnce();

        verify(operationService).markFailed(eq(1601L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
    }

    @Test
    public void keepsPendingOperationWithinTimeoutUntouched() {
        CloudOperation fresh = pendingOp(1602L, OperationAction.CREATE_VPC, "vpc-fresh");
        fresh.setCreateTime(Date.from(BASE_TIME.minusSeconds(60)));
        when(operationDao.selectStalePending(anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(fresh));

        poller.pollOnce();

        verify(operationService, never()).markFailed(eq(1602L), anyString(), anyString(), any());
    }

    /**
     * JDBC 的 serverTimezone 与 MySQL 服务器时区不一致时，回读的 create_time 会被整体平移
     * （本地开发栈：MySQL 跑 UTC、应用按 Asia/Shanghai 解析 ⇒ 回读时间比真实时间早 8 小时）。
     * 此时「刚创建的操作」看起来像 8 小时前的旧操作；超时判定必须以数据库自己算出的
     * elapsed_seconds 为准，否则秒级新建的操作会被立刻判成超时。
     */
    @Test
    public void doesNotTimeOutFreshOperationWhenReadBackCreateTimeIsShiftedByTimezoneMismatch() {
        CloudOperation fresh = runningOp(1607L, OperationAction.CREATE_VM, null);
        // 回读时间戳看起来是 8 小时前（时区错位），但数据库算出的存活时间只有 5 秒
        fresh.setCreateTime(Date.from(BASE_TIME.minusSeconds(8 * 3600)));
        fresh.setElapsedSeconds(5L);
        when(operationDao.selectRunning(anyInt())).thenReturn(Collections.singletonList(fresh));
        when(operationDao.selectTimedOutRunning(anyInt(), anyInt())).thenReturn(Collections.emptyList());

        poller.pollOnce();

        verify(operationService, never()).markFailed(eq(1607L), anyString(), anyString(), any());
    }

    @Test
    public void timesOutOperationWhenDatabaseReportsElapsedSecondsBeyondTimeout() {
        CloudOperation old = runningOp(1608L, OperationAction.CREATE_VM, null);
        old.setCreateTime(Date.from(BASE_TIME.minusSeconds(31 * 60)));
        old.setElapsedSeconds(31 * 60L);
        when(operationDao.selectRunning(anyInt())).thenReturn(Collections.singletonList(old));
        when(operationDao.selectTimedOutRunning(anyInt(), anyInt())).thenReturn(Collections.singletonList(old));

        poller.pollOnce();

        verify(operationService).markFailed(eq(1608L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
    }

    @Test
    public void doesNotReapRunningOperationAsStalePending() {
        CloudOperation running = runningOp(1603L, OperationAction.START_VM, "c-1");
        running.setCreateTime(Date.from(BASE_TIME.minusSeconds(31 * 60)));
        when(operationDao.selectStalePending(anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(running));

        poller.pollOnce();

        verify(operationService, never()).markFailed(eq(1603L), anyString(), anyString(), any());
    }

    @Test
    public void timesOutRunningOperationThatWasNotSelectedInThisTick() {
        List<CloudOperation> batch = new ArrayList<CloudOperation>();
        for (long i = 1; i <= 50; i++) {
            batch.add(runningOp(1700 + i, OperationAction.START_VM, "c-" + i));
        }
        // 第 51 条：落在本轮批次之外，且已超过整体超时时间
        CloudOperation beyondBatch = runningOp(1751L, OperationAction.START_VM, "c-51");
        beyondBatch.setCreateTime(Date.from(BASE_TIME.minusSeconds(31 * 60)));

        when(operationDao.selectRunning(50)).thenReturn(batch);
        when(operationDao.selectTimedOutRunning(anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(beyondBatch));
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.<VmInstance>emptyList());

        poller.pollOnce();

        // 未进入本轮批次的操作也必须按 create_time 判超时
        verify(operationService).markFailed(eq(1751L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
    }

    @Test
    public void marksVpcRowFailedWhenCreateOperationTimesOut() {
        CloudOperation op = runningOp(1801L, OperationAction.CREATE_VPC, "vpc-new");
        op.setCreateTime(Date.from(BASE_TIME.minusSeconds(31 * 60)));
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));

        Vpc live = new Vpc();
        live.setVpcId("vpc-new");
        live.setStatus("Pending");
        when(provider.listVpcs(any(CloudCredential.class), eq("local"), isNull()))
                .thenReturn(Collections.singletonList(live));

        CloudVpc row = new CloudVpc();
        row.setId(81L);
        when(vpcDao.selectByCloudId("docker", "local", "vpc-new")).thenReturn(row);

        poller.pollOnce();

        verify(vpcDao).updateStatus(81L, NetworkResourceStatus.FAILED);
        verify(operationService).markFailed(eq(1801L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
    }

    @Test
    public void doesNotCompleteVpcCreateWhenProviderStatusIsNull() {
        CloudOperation op = runningOp(1901L, OperationAction.CREATE_VPC, "vpc-new");
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));

        Vpc live = new Vpc();
        live.setVpcId("vpc-new");
        live.setStatus(null);
        when(provider.listVpcs(any(CloudCredential.class), eq("local"), isNull()))
                .thenReturn(Collections.singletonList(live));

        poller.pollOnce();

        verify(operationService, never()).markSuccess(eq(1901L), any());
        verify(operationService).touch(1901L);
    }

    @Test
    public void createOperationTracksReusedRowWhoseCreateOperationBelongsToAnotherOperation() {
        properties.getOperation().setSshProbeEnabled(false);
        // 幂等重试复用既有行时，该行的 create_operation_id 仍属于首次创建的操作
        CloudOperation op = runningOp(1002L, OperationAction.CREATE_VM, null);
        op.setResultJson("{\"vmIds\":[71],\"instanceIds\":[\"c-reused\"]}");
        CloudVm reused = vmRow(71L, "c-reused", "PENDING", "RUNNING", 501L);

        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(vmDao.selectByCreateOperationId(1002L)).thenReturn(Collections.<CloudVm>emptyList());
        when(vmDao.selectByIds(Collections.singletonList(71L))).thenReturn(Collections.singletonList(reused));
        when(provider.listInstances(any(CloudCredential.class), eq("local"), any(VmFilter.class)))
                .thenReturn(Collections.singletonList(providerVm("c-reused", "10.228.0.11", VmStatus.RUNNING)));

        poller.pollOnce();

        verify(operationService).markSuccess(eq(1002L), isNull());
        verify(vmDao).clearTargetStatusByIds(Collections.singletonList(71L));
    }

    @Test
    public void marksVpcRowFailedWhenDeleteOperationTimesOut() {
        CloudOperation op = runningOp(1003L, OperationAction.DELETE_VPC, "vpc-old");
        op.setCreateTime(Date.from(BASE_TIME.minusSeconds(31 * 60)));
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(provider.listVpcs(any(CloudCredential.class), eq("local"), isNull()))
                .thenReturn(Collections.singletonList(vpc("vpc-old")));

        CloudVpc row = new CloudVpc();
        row.setId(91L);
        when(vpcDao.selectByCloudId("docker", "local", "vpc-old")).thenReturn(row);

        poller.pollOnce();

        // 删除失败后资源行必须离开在途状态（Deleting），否则同步永远不会把它恢复成 Available
        verify(vpcDao).updateStatus(91L, NetworkResourceStatus.FAILED);
        verify(operationService).markFailed(eq(1003L), eq(OperationErrorCode.TIMEOUT), anyString(), isNull());
    }

    @Test
    public void marksSubnetRowFailedWhenDeleteOperationFailsWithReferenceConflict() {
        CloudOperation op = runningOp(1004L, OperationAction.DELETE_SUBNET, "subnet-old");
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));
        when(provider.listSubnets(any(CloudCredential.class), eq("local"), isNull(), isNull()))
                .thenReturn(Collections.<Subnet>emptyList());

        CloudSubnet row = new CloudSubnet();
        row.setId(92L);
        when(subnetDao.selectByCloudId("docker", "local", "subnet-old")).thenReturn(row);
        when(vmDao.countActiveBySubnet("docker", "local", "subnet-old")).thenReturn(1L);

        poller.pollOnce();

        verify(subnetDao).updateStatus(92L, NetworkResourceStatus.FAILED);
        verify(operationService).markFailed(eq(1004L), eq("CONFLICT"), anyString(), isNull());
    }

    @Test
    public void marksVpcRowFailedWhenDeleteOperationFailsWithExpiredCredential() {
        CloudCredential expired = new CloudCredential();
        expired.setId(2L);
        expired.setProviderCode("docker");
        expired.setAuthType(CredentialAuthType.STS_TOKEN);
        expired.setTokenExpiration(Date.from(BASE_TIME.minusSeconds(60)));
        when(credentialService.loadDto(2L)).thenReturn(expired);

        CloudOperation op = runningOp(1005L, OperationAction.DELETE_VPC, "vpc-old");
        op.setCredentialId(2L);
        when(operationDao.selectRunning(50)).thenReturn(Collections.singletonList(op));

        CloudVpc row = new CloudVpc();
        row.setId(93L);
        when(vpcDao.selectByCloudId("docker", "local", "vpc-old")).thenReturn(row);

        poller.pollOnce();

        // 删除操作失败后资源行必须离开在途状态（Deleting）
        verify(vpcDao).updateStatus(93L, NetworkResourceStatus.FAILED);
        verify(operationService).markFailed(eq(1005L), eq("CREDENTIAL_EXPIRED"), anyString(), isNull());
    }

    private Vpc vpc(String vpcId) {
        Vpc vpc = new Vpc();
        vpc.setVpcId(vpcId);
        vpc.setStatus("Available");
        return vpc;
    }

    private CloudOperation runningOp(Long id, OperationAction action, String resourceId) {
        CloudOperation op = new CloudOperation();
        op.setId(id);
        op.setCredentialId(1L);
        op.setProviderCode("docker");
        op.setRegionId("local");
        op.setResourceType(action.getResourceType());
        op.setResourceId(resourceId);
        op.setAction(action.name());
        op.setStatus(OperationService.STATUS_RUNNING);
        op.setTargetStatus(action.getTargetStatus());
        op.setCreateTime(Date.from(BASE_TIME));
        op.setUpdateTime(Date.from(BASE_TIME));
        return op;
    }

    private CloudOperation pendingOp(Long id, OperationAction action, String resourceId) {
        CloudOperation op = new CloudOperation();
        op.setId(id);
        op.setCredentialId(1L);
        op.setProviderCode("docker");
        op.setRegionId("local");
        op.setResourceType(action.getResourceType());
        op.setResourceId(resourceId);
        op.setAction(action.name());
        op.setStatus(OperationService.STATUS_PENDING);
        op.setTargetStatus(action.getTargetStatus());
        op.setCreateTime(Date.from(BASE_TIME));
        op.setUpdateTime(Date.from(BASE_TIME));
        return op;
    }

    private CloudVm vmRow(Long id, String instanceId, String status, String targetStatus, Long createOpId) {
        CloudVm vm = new CloudVm();
        vm.setId(id);
        vm.setCredentialId(1L);
        vm.setProviderCode("docker");
        vm.setRegionId("local");
        vm.setZoneId("devnet-1");
        vm.setInstanceId(instanceId);
        vm.setCreateOperationId(createOpId);
        vm.setStatus(status);
        vm.setTargetStatus(targetStatus);
        return vm;
    }

    private VmInstance providerVm(String instanceId, String privateIp, VmStatus status) {
        VmInstance inst = new VmInstance();
        inst.setInstanceId(instanceId);
        inst.setName("cpa-vm-" + instanceId);
        inst.setPrivateIp(privateIp);
        inst.setStatus(status);
        inst.setCpu(2);
        inst.setMemoryGb(4);
        inst.setDiskGb(40);
        inst.setZoneId("devnet-1");
        inst.setSubnetId("subnet-devnet-1");
        inst.setVpcId("vpc-local");
        inst.setOsType("ubuntu");
        return inst;
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
