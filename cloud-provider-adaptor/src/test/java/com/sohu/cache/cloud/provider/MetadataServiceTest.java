package com.sohu.cache.cloud.provider;

import com.google.common.base.Ticker;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.provider.docker.DockerModelMapper;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MetadataService 单元测试（TTL 缓存命中/过期、invalidate 及规格资格与排序）
 */
@RunWith(MockitoJUnitRunner.class)
public class MetadataServiceTest {

    @Mock
    private CredentialService credentialService;
    @Mock
    private CloudProviderRegistry providerRegistry;
    @Mock
    private CloudProvider provider;

    private AtomicLong nanos;
    private MetadataService metadataService;
    private CloudCredential cred;

    @Before
    public void setUp() {
        nanos = new AtomicLong(0L);
        Ticker ticker = new Ticker() {
            @Override
            public long read() {
                return nanos.get();
            }
        };
        CpaProperties props = new CpaProperties();
        props.getProvider().setMetadataCacheMinutes(10);
        VmRules rules = new VmRules(props);
        metadataService = new MetadataService(credentialService, providerRegistry, rules, props, ticker);

        cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");
        cred.setAuthType(CredentialAuthType.RUNTIME_IDENTITY);
        when(credentialService.loadDto(1L)).thenReturn(cred);
        when(providerRegistry.get("docker")).thenReturn(provider);
    }

    @Test
    public void cachesMetadataUntilTtlExpiryAndRespectsInvalidate() {
        when(provider.listRegions(cred)).thenReturn(Collections.singletonList(new Region("local", "本地Docker")));

        List<Region> r1 = metadataService.listRegions(1L);
        List<Region> r2 = metadataService.listRegions(1L);
        assertThat(r1).hasSize(1);
        assertThat(r2).hasSize(1);
        verify(provider, times(1)).listRegions(cred);

        // 超过 10 分钟 TTL 后重新查询
        nanos.addAndGet(TimeUnit.MINUTES.toNanos(11));
        metadataService.listRegions(1L);
        verify(provider, times(2)).listRegions(cred);

        // 显式 invalidate 后重新查询
        metadataService.invalidate(1L);
        metadataService.listRegions(1L);
        verify(provider, times(3)).listRegions(cred);
    }

    @Test
    public void evaluatesEligibilityFlagsAndSortsSpecsByCpuMemoryAndName() {
        List<InstanceSpec> raw = DockerModelMapper.parseSpecs(
                "dev-4vcpu-8gb(4,8192,x86_64),dev-1vcpu-2gb(1,2048,x86_64),dev-2vcpu-4gb-arm(2,4096,arm64),dev-2vcpu-4gb(2,4096,x86_64)");
        when(provider.listInstanceSpecs(cred, "local", "devnet-1")).thenReturn(raw);

        List<InstanceSpec> specs = metadataService.listInstanceSpecs(1L, "local", "devnet-1");

        assertThat(specs).extracting("instanceType")
                .containsExactly("dev-1vcpu-2gb", "dev-2vcpu-4gb", "dev-2vcpu-4gb-arm", "dev-4vcpu-8gb");
        assertThat(specs.get(0).isEligible()).isFalse();
        assertThat(specs.get(0).getIneligibleReason()).isEqualTo("BELOW_FLOOR");
        assertThat(specs.get(1).isEligible()).isTrue();
        assertThat(specs.get(1).getIneligibleReason()).isNull();
        assertThat(specs.get(2).isEligible()).isFalse();
        assertThat(specs.get(2).getIneligibleReason()).isEqualTo("ARCH_NOT_ALLOWED");
        assertThat(specs.get(3).isEligible()).isTrue();
    }

    @Test
    public void marksUnavailableZoneAndDisallowedFamilyAsIneligible() {
        CpaProperties props = new CpaProperties();
        props.getVm().getAllowedFamilies().put("docker", Collections.singletonList("g7"));
        MetadataService strictFamilyService = new MetadataService(
                credentialService, providerRegistry, new VmRules(props), props, Ticker.systemTicker());

        InstanceSpec unavailable = new InstanceSpec();
        unavailable.setInstanceType("dev-2vcpu-4gb");
        unavailable.setCpu(2);
        unavailable.setMemoryMb(4096);
        unavailable.setArch("x86_64");
        unavailable.setFamily("g7");
        unavailable.setAvailableInZone(false);

        InstanceSpec wrongFamily = new InstanceSpec();
        wrongFamily.setInstanceType("dev-4vcpu-8gb");
        wrongFamily.setCpu(4);
        wrongFamily.setMemoryMb(8192);
        wrongFamily.setArch("x86_64");
        wrongFamily.setFamily("burstable");
        wrongFamily.setAvailableInZone(true);

        when(provider.listInstanceSpecs(cred, "local", "devnet-2"))
                .thenReturn(java.util.Arrays.asList(unavailable, wrongFamily));

        List<InstanceSpec> specs = strictFamilyService.listInstanceSpecs(1L, "local", "devnet-2");
        assertThat(specs.get(0).isEligible()).isFalse();
        assertThat(specs.get(0).getIneligibleReason()).isEqualTo("NOT_AVAILABLE_IN_ZONE");
        assertThat(specs.get(1).isEligible()).isFalse();
        assertThat(specs.get(1).getIneligibleReason()).isEqualTo("FAMILY_NOT_ALLOWED");
    }
}
