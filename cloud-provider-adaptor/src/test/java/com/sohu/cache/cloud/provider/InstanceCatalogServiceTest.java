package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * InstanceCatalogService 单元测试：验证价格表叠加、资格保留与 find 检索
 */
@RunWith(MockitoJUnitRunner.class)
public class InstanceCatalogServiceTest {

    @Mock
    private MetadataService metadataService;
    @Mock
    private CredentialService credentialService;

    @Test
    public void enrichesSpecsWithPriceTableAndFindsByType() {
        CloudCredential cred = new CloudCredential();
        cred.setId(1L);
        cred.setProviderCode("docker");
        when(credentialService.loadDto(1L)).thenReturn(cred);

        InstanceSpec s1 = new InstanceSpec();
        s1.setInstanceType("dev-1vcpu-2gb");
        s1.setCpu(1);
        s1.setMemoryMb(2048);
        s1.setEligible(false);
        s1.setIneligibleReason("BELOW_FLOOR");

        InstanceSpec s2 = new InstanceSpec();
        s2.setInstanceType("dev-2vcpu-4gb");
        s2.setCpu(2);
        s2.setMemoryMb(4096);
        s2.setEligible(true);

        when(metadataService.listInstanceSpecs(1L, "local", "devnet-1")).thenReturn(Arrays.asList(s1, s2));

        PriceTable priceTable = new PriceTable();
        priceTable.reload();

        InstanceCatalogService catalog = new InstanceCatalogService(metadataService, credentialService, priceTable);
        List<InstanceSpec> specs = catalog.list(1L, "local", "devnet-1");

        assertThat(specs).hasSize(2);
        assertThat(specs.get(0).isEligible()).isFalse();
        assertThat(specs.get(1).getHourlyPrice()).isEqualTo(0.02);
        assertThat(specs.get(1).getMonthlyEstimate()).isEqualTo(14.6);
        assertThat(catalog.find(1L, "local", "devnet-1", "dev-2vcpu-4gb")).isNotNull();
        assertThat(catalog.find(1L, "local", "devnet-1", "nonexistent")).isNull();
    }
}
