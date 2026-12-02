package com.sohu.cache.cloud.network;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.network.dao.CloudSubnetDao;
import com.sohu.cache.cloud.network.dao.CloudVpcDao;
import com.sohu.cache.cloud.network.dto.CreateSubnetRequest;
import com.sohu.cache.cloud.network.dto.CreateVpcRequest;
import com.sohu.cache.cloud.network.dto.SyncNetworkResponse;
import com.sohu.cache.cloud.network.entity.CloudSubnet;
import com.sohu.cache.cloud.network.entity.CloudVpc;
import com.sohu.cache.cloud.operation.OperationService;
import com.sohu.cache.cloud.operation.dao.CloudOperationDao;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.operation.entity.CloudOperation;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.vm.dao.CloudVmDao;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * NetworkService 单元测试：覆盖 VPC/子网同步纳管、managed=0 删除保护、Docker 创建拦截与异步创建/删除
 */
@RunWith(MockitoJUnitRunner.class)
public class NetworkServiceTest {

    @Mock
    private CloudVpcDao vpcDao;
    @Mock
    private CloudSubnetDao subnetDao;
    @Mock
    private CloudVmDao vmDao;
    @Mock
    private CredentialService credentialService;
    @Mock
    private CloudProviderRegistry providerRegistry;
    @Mock
    private CloudProvider provider;
    @Mock
    private CloudOperationDao operationDao;

    private NetworkService service;

    @Before
    public void setUp() {
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1730419200L), ZoneOffset.UTC);
        OperationService operationService = new OperationService(operationDao, clock);
        when(operationDao.insert(any(CloudOperation.class))).thenAnswer(inv -> {
            ((CloudOperation) inv.getArgument(0)).setId(500L);
            return 1;
        });
        service = new NetworkService(vpcDao, subnetDao, vmDao, credentialService, providerRegistry, operationService, null);
    }

    @Test
    public void syncVpcsAdoptsUnknownAsUnmanagedAndPreservesManagedFlagOnExisting() {
        CloudCredential cred = cred(1L, "docker");
        when(credentialService.loadDto(1L)).thenReturn(cred);
        when(providerRegistry.get("docker")).thenReturn(provider);
        when(provider.listVpcs(cred, "local", null)).thenReturn(
                Collections.singletonList(new Vpc("vpc-local", "cpa-devnet", "172.28.0.0/24", true, "Available")));
        when(vpcDao.selectByCloudId("docker", "local", "vpc-local")).thenReturn(null);

        SyncNetworkResponse res = service.syncVpcs(1L, "local");
        assertThat(res.getSynced()).isEqualTo(1);
        assertThat(res.getAdopted()).isEqualTo(1);

        ArgumentCaptor<CloudVpc> cap = ArgumentCaptor.forClass(CloudVpc.class);
        verify(vpcDao).insert(cap.capture());
        assertThat(cap.getValue().getManaged()).isEqualTo(0);

        // 已存在 managed=1 行：再次 sync 不覆盖 managed
        CloudVpc existing = new CloudVpc();
        existing.setId(10L);
        existing.setManaged(1);
        when(vpcDao.selectByCloudId("docker", "local", "vpc-local")).thenReturn(existing);
        SyncNetworkResponse res2 = service.syncVpcs(1L, "local");
        assertThat(res2.getAdopted()).isEqualTo(0);
        assertThat(existing.getManaged()).isEqualTo(1);
        verify(vpcDao).updateById(existing);
    }

    @Test
    public void rejectsCreateVpcOnDockerAndDeletesOnlyManagedVpcWithoutSubnets() {
        CloudCredential dockerCred = cred(1L, "docker");
        when(credentialService.loadDtoForWrite(1L)).thenReturn(dockerCred);

        CreateVpcRequest req = new CreateVpcRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setName("extra-vpc");
        req.setCidrBlock("10.0.0.0/16");
        assertThatThrownBy(() -> service.createVpc(req, "cachecloud-web"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);

        // 仅纳管行删除 -> 409
        CloudVpc adopted = new CloudVpc();
        adopted.setId(2L);
        adopted.setManaged(0);
        when(vpcDao.selectById(2L)).thenReturn(adopted);
        assertThatThrownBy(() -> service.deleteVpc(2L, "cachecloud-web"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);

        // 自建行但仍有子网 -> 409
        CloudVpc managed = new CloudVpc();
        managed.setId(3L);
        managed.setCredentialId(2L);
        managed.setProviderCode("mock");
        managed.setRegionId("mock-region-1");
        managed.setVpcId("vpc-mock-99");
        managed.setManaged(1);
        when(vpcDao.selectById(3L)).thenReturn(managed);
        when(subnetDao.countByVpc("mock", "mock-region-1", "vpc-mock-99")).thenReturn(1L);
        assertThatThrownBy(() -> service.deleteVpc(3L, "cachecloud-web"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
        verify(provider, never()).deleteVpc(any(), any(), any());
    }

    @Test
    public void createsAndDeletesManagedVpcAndSubnetOnMockProviderThroughOperations() {
        CloudCredential mockCred = cred(2L, "mock");
        when(credentialService.loadDtoForWrite(2L)).thenReturn(mockCred);
        when(credentialService.loadDto(2L)).thenReturn(mockCred);
        when(providerRegistry.get("mock")).thenReturn(provider);
        when(provider.createVpc(mockCred, "mock-region-1", "my-vpc", "10.10.0.0/16", null)).thenReturn("vpc-mock-10");
        when(provider.createSubnet(mockCred, "mock-region-1", "mock-zone-a", "vpc-mock-10", "sub-a", "10.10.1.0/24"))
                .thenReturn("subnet-mock-10");

        CreateVpcRequest vpcReq = new CreateVpcRequest();
        vpcReq.setCredentialId(2L);
        vpcReq.setRegionId("mock-region-1");
        vpcReq.setName("my-vpc");
        vpcReq.setCidrBlock("10.10.0.0/16");
        OperationVO vpcOp = service.createVpc(vpcReq, "cachecloud-web");
        assertThat(vpcOp.getAction()).isEqualTo("CREATE_VPC");
        assertThat(vpcOp.getResourceId()).isEqualTo("vpc-mock-10");

        CreateSubnetRequest subReq = new CreateSubnetRequest();
        subReq.setCredentialId(2L);
        subReq.setRegionId("mock-region-1");
        subReq.setZoneId("mock-zone-a");
        subReq.setVpcId("vpc-mock-10");
        subReq.setName("sub-a");
        subReq.setCidrBlock("10.10.1.0/24");
        OperationVO subOp = service.createSubnet(subReq, "cachecloud-web");
        assertThat(subOp.getAction()).isEqualTo("CREATE_SUBNET");
        assertThat(subOp.getResourceId()).isEqualTo("subnet-mock-10");

        // syncSubnets 纳管验证
        when(provider.listSubnets(mockCred, "mock-region-1", "vpc-mock-10", null)).thenReturn(
                Collections.singletonList(new Subnet("subnet-mock-a", "vpc-mock-10", "mock-zone-a", "a", "10.10.2.0/24", 200)));
        SyncNetworkResponse syncSub = service.syncSubnets(2L, "mock-region-1", "vpc-mock-10");
        assertThat(syncSub.getSynced()).isEqualTo(1);
        assertThat(syncSub.getAdopted()).isEqualTo(1);

        // 删除自建子网
        CloudSubnet managedSub = new CloudSubnet();
        managedSub.setId(5L);
        managedSub.setCredentialId(2L);
        managedSub.setProviderCode("mock");
        managedSub.setRegionId("mock-region-1");
        managedSub.setSubnetId("subnet-mock-10");
        managedSub.setManaged(1);
        when(subnetDao.selectById(5L)).thenReturn(managedSub);
        OperationVO delSubOp = service.deleteSubnet(5L, "cachecloud-web");
        assertThat(delSubOp.getAction()).isEqualTo("DELETE_SUBNET");
        verify(provider).deleteSubnet(mockCred, "mock-region-1", "subnet-mock-10");
        verify(subnetDao).updateStatus(eq(5L), eq("Deleting"));
    }

    @Test
    public void deleteVpcAndDeleteSubnetRejectWhenActiveVmsExist() {
        CloudVpc vpc = new CloudVpc();
        vpc.setId(7L);
        vpc.setCredentialId(2L);
        vpc.setProviderCode("mock");
        vpc.setRegionId("mock-region-1");
        vpc.setVpcId("vpc-busy");
        vpc.setManaged(1);
        when(vpcDao.selectById(7L)).thenReturn(vpc);
        when(subnetDao.countByVpc("mock", "mock-region-1", "vpc-busy")).thenReturn(0L);
        when(vmDao.countActiveByVpc("mock", "mock-region-1", "vpc-busy")).thenReturn(2L);

        assertThatThrownBy(() -> service.deleteVpc(7L, "cachecloud-web"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT)
                .hasMessageContaining("活跃云主机");

        CloudSubnet sub = new CloudSubnet();
        sub.setId(8L);
        sub.setCredentialId(2L);
        sub.setProviderCode("mock");
        sub.setRegionId("mock-region-1");
        sub.setSubnetId("subnet-busy");
        sub.setManaged(1);
        when(subnetDao.selectById(8L)).thenReturn(sub);
        when(vmDao.countActiveBySubnet("mock", "mock-region-1", "subnet-busy")).thenReturn(1L);

        assertThatThrownBy(() -> service.deleteSubnet(8L, "cachecloud-web"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT)
                .hasMessageContaining("活跃云主机");
        verify(provider, never()).deleteVpc(any(), any(), any());
        verify(provider, never()).deleteSubnet(any(), any(), any());
    }

    private CloudCredential cred(Long id, String providerCode) {
        CloudCredential c = new CloudCredential();
        c.setId(id);
        c.setProviderCode(providerCode);
        c.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        return c;
    }
}
