package com.sohu.cache.cloud.network;

import com.sohu.cache.cloud.common.GlobalExceptionHandler;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.network.dto.SubnetVO;
import com.sohu.cache.cloud.network.dto.SyncNetworkResponse;
import com.sohu.cache.cloud.network.dto.VpcVO;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * VpcController 与 SubnetController MockMvc 单元测试
 */
@RunWith(MockitoJUnitRunner.class)
public class VpcAndSubnetControllerTest {

    @Mock
    private NetworkService networkService;

    private MockMvc mockMvc;

    @Before
    public void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new VpcController(networkService), new SubnetController(networkService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestIdFilter())
                .build();
    }

    @Test
    public void vpcAndSubnetEndpointsReturn200ForReadSyncAnd202ForMutations() throws Exception {
        VpcVO vpc = new VpcVO();
        vpc.setId(1L);
        vpc.setVpcId("vpc-local");
        when(networkService.listVpcs(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(PageResult.of(1L, 1, 20, Collections.singletonList(vpc)));
        when(networkService.syncVpcs(1L, "local")).thenReturn(new SyncNetworkResponse(1, 1));
        OperationVO op = new OperationVO();
        op.setId(101L);
        op.setAction("CREATE_VPC");
        op.setStatus("RUNNING");
        when(networkService.createVpc(any(), anyString())).thenReturn(op);
        when(networkService.deleteVpc(eq(1L), anyString())).thenReturn(op);

        SubnetVO sub = new SubnetVO();
        sub.setId(2L);
        sub.setSubnetId("subnet-devnet-1");
        when(networkService.listSubnets(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(PageResult.of(1L, 1, 20, Collections.singletonList(sub)));
        when(networkService.syncSubnets(1L, "local", "vpc-local")).thenReturn(new SyncNetworkResponse(2, 2));
        when(networkService.createSubnet(any(), anyString())).thenReturn(op);
        when(networkService.deleteSubnet(eq(2L), anyString())).thenReturn(op);

        mockMvc.perform(get("/v1/vpcs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].vpcId").value("vpc-local"));
        mockMvc.perform(post("/v1/vpcs/sync").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.adopted").value(1));
        mockMvc.perform(post("/v1/vpcs").requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\",\"name\":\"v\",\"cidrBlock\":\"10.0.0.0/16\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.id").value(101));
        mockMvc.perform(delete("/v1/vpcs/1").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isAccepted());

        mockMvc.perform(get("/v1/subnets")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].subnetId").value("subnet-devnet-1"));
        mockMvc.perform(post("/v1/subnets/sync").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\",\"vpcId\":\"vpc-local\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.adopted").value(2));
        mockMvc.perform(post("/v1/subnets").requestAttr("cpa.client", "cachecloud-web")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\",\"zoneId\":\"devnet-1\",\"vpcId\":\"vpc-local\",\"name\":\"s\",\"cidrBlock\":\"10.0.1.0/24\"}"))
                .andExpect(status().isAccepted());
        mockMvc.perform(delete("/v1/subnets/2").requestAttr("cpa.client", "cachecloud-web"))
                .andExpect(status().isAccepted());
    }
}
