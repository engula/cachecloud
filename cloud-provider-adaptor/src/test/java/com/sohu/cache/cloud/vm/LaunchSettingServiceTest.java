package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.credential.AuditLogService;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.InstanceCatalogService;
import com.sohu.cache.cloud.provider.MetadataService;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.Zone;
import com.sohu.cache.cloud.vm.dao.CloudLaunchSettingDao;
import com.sohu.cache.cloud.vm.dto.LaunchSettingVO;
import com.sohu.cache.cloud.vm.dto.LaunchSettingsBundleVO;
import com.sohu.cache.cloud.vm.dto.SaveLaunchSettingRequest;
import com.sohu.cache.cloud.vm.entity.CloudLaunchSetting;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * LaunchSettingService 单元测试：覆盖非法保存拦截不落库、合法保存落库并审计以及 DATA/SENTINEL/DEFAULT/YAML 合并链
 */
@RunWith(MockitoJUnitRunner.class)
public class LaunchSettingServiceTest {

    @Mock
    private CloudLaunchSettingDao launchSettingDao;
    @Mock
    private CredentialService credentialService;
    @Mock
    private CloudProviderRegistry providerRegistry;
    @Mock
    private CloudProvider provider;
    @Mock
    private MetadataService metadataService;
    @Mock
    private InstanceCatalogService catalogService;
    @Mock
    private AuditLogService auditLogService;

    private LaunchSettingService service;

    @Before
    public void setUp() {
        CpaProperties.Vm vmProps = new CpaProperties.Vm();
        vmProps.getDefaultInstanceType().put("docker", "dev-2vcpu-4gb");
        service = new LaunchSettingService(launchSettingDao, credentialService, providerRegistry,
                metadataService, catalogService, new LaunchRequestValidator(), new VmRules(vmProps), auditLogService);
    }

    @Test
    public void rejectsBelowFloorOrUnknownTypeOnSaveWithoutPersisting() {
        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");
        when(credentialService.loadDto(1L)).thenReturn(cred);
        when(providerRegistry.get("docker")).thenReturn(provider);
        when(metadataService.listZones(1L, "local")).thenReturn(Collections.singletonList(new Zone("devnet-1", "devnet-1", "local")));
        when(metadataService.listImages(1L, "local", null)).thenReturn(Collections.singletonList(
                new Image("cpa-dev-vm:ubuntu-22.04", "Ubuntu 22.04", "ubuntu", "22.04", "x86_64")));
        when(provider.listSubnets(cred, "local", null, null)).thenReturn(Collections.singletonList(
                new Subnet("subnet-devnet-1", "vpc-local", "devnet-1", "s1", "172.28.0.0/24", 100)));

        InstanceSpec floorSpec = new InstanceSpec();
        floorSpec.setInstanceType("dev-1vcpu-2gb");
        floorSpec.setCpu(1);
        floorSpec.setEligible(false);
        floorSpec.setIneligibleReason("BELOW_FLOOR");
        when(catalogService.list(1L, "local", "devnet-1")).thenReturn(Collections.singletonList(floorSpec));

        SaveLaunchSettingRequest req = new SaveLaunchSettingRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setRoleScope("DATA");
        req.setZoneId("devnet-1");
        req.setInstanceType("dev-1vcpu-2gb");

        assertThatThrownBy(() -> service.save(req, "cachecloud-web", "127.0.0.1"))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
        verify(launchSettingDao, never()).insert(any());
        verify(launchSettingDao, never()).updateById(any());
    }

    @Test
    public void savesValidSettingWithAuditAndMergesRoleScopeOverDefaultOverYaml() {
        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");
        when(credentialService.loadDto(1L)).thenReturn(cred);
        when(providerRegistry.get("docker")).thenReturn(provider);
        when(metadataService.listZones(1L, "local")).thenReturn(Collections.singletonList(new Zone("devnet-1", "devnet-1", "local")));
        when(metadataService.listImages(1L, "local", null)).thenReturn(Collections.singletonList(
                new Image("cpa-dev-vm:ubuntu-22.04", "Ubuntu 22.04", "ubuntu", "22.04", "x86_64")));
        when(provider.listSubnets(cred, "local", null, null)).thenReturn(Collections.singletonList(
                new Subnet("subnet-devnet-1", "vpc-local", "devnet-1", "s1", "172.28.0.0/24", 100)));

        InstanceSpec okSpec = new InstanceSpec();
        okSpec.setInstanceType("dev-4vcpu-8gb");
        okSpec.setCpu(4);
        okSpec.setMemoryMb(8192);
        okSpec.setArch("x86_64");
        okSpec.setEligible(true);
        when(catalogService.list(1L, "local", "devnet-1")).thenReturn(Collections.singletonList(okSpec));

        SaveLaunchSettingRequest req = new SaveLaunchSettingRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setRoleScope("DATA");
        req.setZoneId("devnet-1");
        req.setSubnetId("subnet-devnet-1");
        req.setInstanceType("dev-4vcpu-8gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setSystemDiskGb(40);

        LaunchSettingVO saved = service.save(req, "cachecloud-web", "127.0.0.1");
        assertThat(saved.getInstanceType()).isEqualTo("dev-4vcpu-8gb");
        verify(launchSettingDao).insert(any(CloudLaunchSetting.class));
        verify(auditLogService).log(eq("cachecloud-web"), eq("UPDATE"), eq("LAUNCH_SETTING"), anyString(), anyString(), eq("127.0.0.1"));

        // 合并链验证：DATA 覆盖 DEFAULT，SENTINEL 无独立记录时回落 DEFAULT -> YAML
        CloudLaunchSetting defRow = new CloudLaunchSetting();
        defRow.setRoleScope("DEFAULT");
        defRow.setImageId("cpa-dev-vm:ubuntu-22.04");
        defRow.setSystemDiskGb(40);

        CloudLaunchSetting dataRow = new CloudLaunchSetting();
        dataRow.setRoleScope("DATA");
        dataRow.setInstanceType("dev-4vcpu-8gb");

        when(launchSettingDao.selectByCredentialAndRegion(1L, "local")).thenReturn(Arrays.asList(defRow, dataRow));

        LaunchSettingsBundleVO dataBundle = service.get(1L, "local", "DATA");
        assertThat(dataBundle.getEffective().getInstanceType()).isEqualTo("dev-4vcpu-8gb");
        assertThat(dataBundle.getEffective().getImageId()).isEqualTo("cpa-dev-vm:ubuntu-22.04");

        LaunchSettingsBundleVO sentinelBundle = service.get(1L, "local", "SENTINEL");
        assertThat(sentinelBundle.getEffective().getInstanceType()).isEqualTo("dev-2vcpu-4gb"); // 回落 YAML
        assertThat(sentinelBundle.getEffective().getImageId()).isEqualTo("cpa-dev-vm:ubuntu-22.04"); // 回落 DEFAULT
    }
}
