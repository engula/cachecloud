package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.common.GlobalExceptionHandler;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.Zone;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MetadataController MockMvc 单元测试
 */
@RunWith(MockitoJUnitRunner.class)
public class MetadataControllerTest {

    @Mock
    private MetadataService metadataService;

    private MockMvc mockMvc;

    @Before
    public void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new MetadataController(metadataService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestIdFilter())
                .build();
    }

    @Test
    public void exposesProvidersRegionsZonesSpecsAndImages() throws Exception {
        Map<String, Object> prov = new LinkedHashMap<String, Object>();
        prov.put("code", "docker");
        prov.put("name", "本地Docker(开发)");
        prov.put("authTypes", Collections.singletonList("RUNTIME_IDENTITY"));
        when(metadataService.listProviders()).thenReturn(Collections.singletonList(prov));
        when(metadataService.listRegions(1L)).thenReturn(Collections.singletonList(new Region("local", "本地Docker")));
        when(metadataService.listZones(1L, "local")).thenReturn(Collections.singletonList(new Zone("devnet-1", "本地可用区 devnet-1", "local")));
        InstanceSpec spec = new InstanceSpec();
        spec.setInstanceType("dev-2vcpu-4gb");
        spec.setCpu(2);
        spec.setMemoryMb(4096);
        spec.setMemoryGb(4);
        spec.setEligible(true);
        when(metadataService.listInstanceSpecs(1L, "local", "devnet-1")).thenReturn(Collections.singletonList(spec));
        when(metadataService.listImages(1L, "local", "ubuntu")).thenReturn(
                Collections.singletonList(new Image("cpa-dev-vm:ubuntu-22.04", "cpa-dev-vm:ubuntu-22.04", "ubuntu", "22.04", "x86_64")));

        mockMvc.perform(get("/v1/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].code").value("docker"));

        mockMvc.perform(get("/v1/credentials/1/regions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].regionId").value("local"));

        mockMvc.perform(get("/v1/credentials/1/regions/local/zones"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].zoneId").value("devnet-1"));

        mockMvc.perform(get("/v1/credentials/1/regions/local/specs").param("zoneId", "devnet-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].instanceType").value("dev-2vcpu-4gb"))
                .andExpect(jsonPath("$.data[0].eligible").value(true));

        mockMvc.perform(get("/v1/credentials/1/regions/local/images").param("osType", "ubuntu"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].imageId").value("cpa-dev-vm:ubuntu-22.04"));
    }

    @Test
    public void exposesPriceTableCurrencyOnReload() throws Exception {
        PriceTable priceTable = new PriceTable();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new MetadataController(metadataService, null, priceTable))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post("/v1/prices/reload"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currency").value("USD"))
                .andExpect(jsonPath("$.data.entries").isNumber());
    }
}
