package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.GlobalExceptionHandler;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.Collections;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OperationController MockMvc 单元测试
 */
@RunWith(MockitoJUnitRunner.class)
public class OperationControllerTest {

    @Mock
    private OperationService operationService;

    private MockMvc mockMvc;

    @Before
    public void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new OperationController(operationService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestIdFilter())
                .build();
    }

    @Test
    public void supportsGetByIdBatchIdsAndPagedList() throws Exception {
        OperationVO op1 = new OperationVO();
        op1.setId(42L);
        op1.setAction("CREATE_VM");
        op1.setStatus("SUCCESS");
        op1.setVmIds(Collections.singletonList(101L));

        when(operationService.get(42L)).thenReturn(op1);
        when(operationService.listByIds(Arrays.asList(42L, 43L))).thenReturn(Collections.singletonList(op1));
        when(operationService.page("RUNNING", "VM", null, 1, 20))
                .thenReturn(PageResult.of(1L, 1, 20, Collections.singletonList(op1)));

        mockMvc.perform(get("/v1/operations/42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(42))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.vmIds[0]").value(101));

        mockMvc.perform(get("/v1/operations").param("ids", "42,43"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(42));

        mockMvc.perform(get("/v1/operations").param("status", "RUNNING").param("resourceType", "VM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(42));
    }
}
