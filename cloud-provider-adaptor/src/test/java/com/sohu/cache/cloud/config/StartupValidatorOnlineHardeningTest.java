package com.sohu.cache.cloud.config;

import com.sohu.cache.cloud.security.ClientKey;
import com.sohu.cache.cloud.vm.InstanceMetadataDetector;
import com.sohu.cache.cloud.vm.NetworkGuard;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 生产（online）配置加固与启动期防误配测试（M6.5）
 */
public class StartupValidatorOnlineHardeningTest {

    private static final String TEST_KEY_32 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    @Test
    @SuppressWarnings("unchecked")
    public void onlineYamlEnforcesLoopbackStrictNetworkAndDisablesDockerAndMock() throws Exception {
        Yaml yaml = new Yaml();
        Map<String, Object> root;
        try (InputStream is = new ClassPathResource("application-online.yml").getInputStream()) {
            root = yaml.load(is);
        }
        Map<String, Object> server = (Map<String, Object>) root.get("server");
        Map<String, Object> management = (Map<String, Object>) root.get("management");
        Map<String, Object> mgmtServer = (Map<String, Object>) management.get("server");
        Map<String, Object> cpa = (Map<String, Object>) root.get("cpa");
        Map<String, Object> docker = (Map<String, Object>) cpa.get("docker");
        Map<String, Object> mockCfg = (Map<String, Object>) cpa.get("mock");
        Map<String, Object> network = (Map<String, Object>) cpa.get("network");

        assertThat(server.get("address")).isEqualTo("127.0.0.1");
        assertThat(mgmtServer.get("address")).isEqualTo("127.0.0.1");
        assertThat(docker.get("enabled")).isEqualTo(Boolean.FALSE);
        assertThat(mockCfg.get("enabled")).isEqualTo(Boolean.FALSE);
        assertThat(network.get("enforce-mode")).isEqualTo("strict");
    }

    @Test
    public void onlineProfileRefusesMockModeAndMismatchingHomeNetworkMetadata() {
        CpaProperties props = validOnlineProperties();
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("online");

        // 1. online 下禁止开启 mock
        props.getMock().setEnabled(true);
        assertThatThrownBy(() -> new StartupValidator(props, env).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cpa.mock.enabled");
        props.getMock().setEnabled(false);

        // 2. online + strict 下元数据 VPC 与配置 home.vpcId 不一致 -> 拒绝启动
        InstanceMetadataDetector mismatchDetector = mock(InstanceMetadataDetector.class);
        when(mismatchDetector.detect("aws")).thenReturn(Optional.of(
                new InstanceMetadataDetector.DetectedMetadata("aws", "i-host", "us-east-1", "us-east-1a", "vpc-actual-999", "10.0.0.10")));
        NetworkGuard mismatchGuard = new NetworkGuard(props, mismatchDetector);
        assertThatThrownBy(() -> new StartupValidator(props, env, mismatchGuard).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("vpc-actual-999");

        // 3. 元数据完全匹配 -> 启动通过
        InstanceMetadataDetector okDetector = mock(InstanceMetadataDetector.class);
        when(okDetector.detect("aws")).thenReturn(Optional.of(
                new InstanceMetadataDetector.DetectedMetadata("aws", "i-host", "us-east-1", "us-east-1a", "vpc-home-001", "10.0.0.10")));
        NetworkGuard okGuard = new NetworkGuard(props, okDetector);
        assertThatCode(() -> new StartupValidator(props, env, okGuard).validate())
                .doesNotThrowAnyException();
    }

    private static CpaProperties validOnlineProperties() {
        CpaProperties props = new CpaProperties();
        props.getCredential().setEncryptKey(TEST_KEY_32);
        ClientKey client = new ClientKey();
        client.setAccessKey("cachecloud-web");
        client.setSecretKey("unit-test-online-secret");
        client.setName("cachecloud-web");
        props.getSecurity().setClients(Collections.singletonList(client));
        props.getBootstrap().setSshMode("keypair");
        props.getBootstrap().setSshPublicKey("ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQunit-test");
        props.getDocker().setEnabled(false);
        props.getMock().setEnabled(false);
        props.getNetwork().setEnforceMode("strict");
        props.getNetwork().getHome().setProviderCode("aws");
        props.getNetwork().getHome().setRegionId("us-east-1");
        props.getNetwork().getHome().setVpcId("vpc-home-001");
        props.getNetwork().getHome().setPrivateIp("10.0.0.10");
        return props;
    }
}
