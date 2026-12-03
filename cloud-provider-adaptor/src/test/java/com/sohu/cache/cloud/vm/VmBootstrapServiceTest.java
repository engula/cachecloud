package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.SecurityGroupSpec;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * VmBootstrapService 单元测试：验证白名单脱敏快照绝不落库密钥/userData，以及安全组自动放行主网 privateIp
 */
public class VmBootstrapServiceTest {

    private CpaProperties properties;
    private CloudProviderRegistry registry;
    private CloudProvider provider;
    private SshKeyPairService sshKeyPairService;
    private VmBootstrapService service;

    @Before
    public void setUp() {
        properties = new CpaProperties();
        properties.getBootstrap().setSshPassword("super-secret-password-never-persist");
        properties.getBootstrap().setSshPublicKey("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITest");
        properties.getBootstrap().setAllowSshCidrs(Collections.singletonList("10.0.0.0/8"));
        properties.getBootstrap().setAllowRedisCidrs(Arrays.asList("10.0.0.0/8", "10.228.0.10/32"));
        properties.getNetwork().getHome().setPrivateIp("10.228.0.10");

        registry = mock(CloudProviderRegistry.class);
        provider = mock(CloudProvider.class);
        sshKeyPairService = mock(SshKeyPairService.class);
        when(registry.get("docker")).thenReturn(provider);
        when(provider.ensureSecurityGroup(any(CloudCredential.class), eq("local"), eq("vpc-local"), any(SecurityGroupSpec.class)))
                .thenReturn("sg-local");

        service = new VmBootstrapService(properties, registry, sshKeyPairService);
    }

    @Test
    public void buildSafeRequestJsonWhitelistsFieldsAndNeverPersistsSecrets() {
        CreateVmRequest req = new CreateVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setVpcId("vpc-local");
        req.setInstanceType("dev-2vcpu-4gb");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(2);
        req.setNamePrefix("redis-node-");
        req.setPlacementRole("PRIMARY");
        req.setAffinityGroup("app-1001");

        InstanceSpec spec = new InstanceSpec();
        spec.setInstanceType("dev-2vcpu-4gb");

        String json = service.buildSafeRequestJson(req, spec, "local", "vpc-local", "devnet-1", "subnet-devnet-1");

        assertTrue(json.contains("\"instanceType\":\"dev-2vcpu-4gb\""));
        assertTrue(json.contains("\"placementRole\":\"PRIMARY\""));
        assertTrue(json.contains("\"affinityGroup\":\"app-1001\""));
        assertFalse(json.contains("super-secret-password"));
        assertFalse(json.contains("userData"));
        assertFalse(json.contains("sshPassword"));
        assertFalse(json.contains("sshPublicKey"));
        assertFalse(json.contains("secretKey"));
    }

    @Test
    public void ensureSecurityGroupPassesEverySubnetCidrToProvider() {
        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");

        service.ensureSecurityGroup(cred, "local", "vpc-local", Arrays.asList("10.0.1.0/24", "10.0.2.0/24"));

        ArgumentCaptor<SecurityGroupSpec> captor = ArgumentCaptor.forClass(SecurityGroupSpec.class);
        verify(provider).ensureSecurityGroup(eq(cred), eq("local"), eq("vpc-local"), captor.capture());
        assertEquals(Arrays.asList("10.0.1.0/24", "10.0.2.0/24"), captor.getValue().getIntraCidrs());
    }

    @Test
    public void ensureSecurityGroupAddsHomePrivateIpWithoutDuplicates() {
        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");

        service.ensureSecurityGroup(cred, "local", "vpc-local", Collections.singletonList("10.228.0.0/24"));

        ArgumentCaptor<SecurityGroupSpec> captor = ArgumentCaptor.forClass(SecurityGroupSpec.class);
        verify(provider).ensureSecurityGroup(eq(cred), eq("local"), eq("vpc-local"), captor.capture());
        SecurityGroupSpec spec = captor.getValue();
        assertTrue(spec.getSshCidrs().contains("10.228.0.10/32"));
        assertTrue(spec.getRedisCidrs().contains("10.228.0.10/32"));
        // 10.228.0.10/32 已在 allowRedisCidrs 中，不应重复添加
        int count = 0;
        for (String cidr : spec.getRedisCidrs()) {
            if ("10.228.0.10/32".equals(cidr)) {
                count++;
            }
        }
        assertTrue(count == 1);
    }

    @Test
    public void rejectsHomePrivateIpConfiguredWithMaskPrefix() {
        properties.getNetwork().getHome().setPrivateIp("10.228.0.10/24");
        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");

        assertThatThrownBy(() -> service.ensureSecurityGroup(cred, "local", "vpc-local", Collections.singletonList("10.228.0.0/24")))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM)
                .hasMessageContaining("private-ip");
        verify(provider, never()).ensureSecurityGroup(any(CloudCredential.class), anyString(), anyString(), any(SecurityGroupSpec.class));
    }

    @Test
    public void renderUserDataBase64ReturnsNullForDockerAndCloudConfigForAliyun() {
        org.junit.Assert.assertNull(service.renderUserDataBase64("docker"));

        String b64 = service.renderUserDataBase64("aliyun");
        org.junit.Assert.assertNotNull(b64);
        String decoded = new String(java.util.Base64.getDecoder().decode(b64), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(decoded.startsWith("#cloud-config\n"));
        assertTrue(decoded.contains("PasswordAuthentication yes"));
    }

    @Test
    public void renderUserDataBase64AlwaysFollowsConfiguredBootstrapSshMode() {
        properties.getBootstrap().setSshMode("keypair");
        properties.getBootstrap().setSshPublicKey("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITest ops@host");

        String decoded = new String(java.util.Base64.getDecoder().decode(service.renderUserDataBase64("aliyun")),
                java.nio.charset.StandardCharsets.UTF_8);

        assertTrue(decoded.contains("ssh_authorized_keys:"));
        assertFalse(decoded.contains("ssh_pwauth: true"));
        assertFalse(decoded.contains("chpasswd:"));
        assertEquals("keypair", service.effectiveSshMode());
    }
}
