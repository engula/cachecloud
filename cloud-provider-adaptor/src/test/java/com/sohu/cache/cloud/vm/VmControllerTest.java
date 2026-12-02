package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.GlobalExceptionHandler;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.SyncVmRequest;
import com.sohu.cache.cloud.vm.dto.SyncVmResponse;
import com.sohu.cache.cloud.vm.dto.VmVO;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * VmController MockMvc 测试：验证 202/200/409 状态码与含点号 IP 路径匹配
 */
public class VmControllerTest {

    private VmService vmService;
    private MockMvc mockMvc;

    @Before
    public void setUp() {
        vmService = mock(VmService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new VmController(vmService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    public void createVmReturns202WithOperationAndVmIds() throws Exception {
        OperationVO op = new OperationVO();
        op.setId(501L);
        op.setAction("CREATE_VM");
        op.setStatus("RUNNING");
        op.setVmIds(Arrays.asList(101L, 102L));
        when(vmService.create(any(CreateVmRequest.class), anyString())).thenReturn(op);

        mockMvc.perform(post("/v1/vms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet-1\",\"imageId\":\"cpa-dev-vm:ubuntu-22.04\",\"count\":2}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(501))
                .andExpect(jsonPath("$.data.vmIds[0]").value(101));
    }

    @Test
    public void getByIpPreservesDottedIpSegment() throws Exception {
        VmVO vm = new VmVO();
        vm.setId(101L);
        vm.setPrivateIp("10.228.0.11");
        vm.setStatus("RUNNING");
        when(vmService.getByIp("10.228.0.11")).thenReturn(vm);

        mockMvc.perform(get("/v1/vms/by-ip/10.228.0.11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(101))
                .andExpect(jsonPath("$.data.privateIp").value("10.228.0.11"));
    }

    @Test
    public void powerAndDeleteEndpointsReturn202AndPropagate409Guard() throws Exception {
        OperationVO op = new OperationVO();
        op.setId(601L);
        op.setAction("STOP_VM");
        op.setStatus("RUNNING");
        when(vmService.stop(eq(101L), eq(false), anyString())).thenReturn(op);

        mockMvc.perform(post("/v1/vms/101/stop"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.id").value(601));

        when(vmService.delete(eq(101L), eq(false), anyBoolean(), anyString()))
                .thenThrow(new CpaException(ErrorCode.CONFLICT, "主机仍在主机池中"));

        mockMvc.perform(post("/v1/vms/101/delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"force\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    public void updateHostPoolAndSyncReturn200() throws Exception {
        VmVO vo = new VmVO();
        vo.setId(101L);
        vo.setHostPoolStatus("REGISTERED");
        when(vmService.updateHostPool(101L, "REGISTERED")).thenReturn(vo);

        mockMvc.perform(put("/v1/vms/101/host-pool")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REGISTERED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hostPoolStatus").value("REGISTERED"));

        when(vmService.sync(any(SyncVmRequest.class))).thenReturn(new SyncVmResponse(2, 1, 0));

        mockMvc.perform(post("/v1/vms/sync")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.synced").value(2))
                .andExpect(jsonPath("$.data.adopted").value(1));
    }
}
