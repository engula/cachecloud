package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.GlobalExceptionHandler;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OperationController MockMvc 单元测试：覆盖短轮询、异步长轮询唤醒与 waitSeconds 边界校验
 */
@RunWith(MockitoJUnitRunner.class)
public class OperationControllerTest {

    @Mock
    private OperationService operationService;

    private OperationWaitRegistry waitRegistry;
    private MockMvc mockMvc;

    @Before
    public void setUp() {
        waitRegistry = new OperationWaitRegistry();
        CpaProperties props = new CpaProperties();
        props.getOperation().setWaitMaxSeconds(30);
        mockMvc = MockMvcBuilders.standaloneSetup(new OperationController(operationService, waitRegistry, props))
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
        OperationVO op2 = new OperationVO();
        op2.setId(43L);
        op2.setAction("CREATE_VM");
        op2.setStatus("RUNNING");

        when(operationService.get(42L)).thenReturn(op1);
        when(operationService.listByIds(Arrays.asList(42L, 43L))).thenReturn(Arrays.asList(op1, op2));
        when(operationService.page("RUNNING", "VM", null, 1, 20))
                .thenReturn(PageResult.of(1L, 1, 20, Collections.singletonList(op1)));

        MvcResult r1 = mockMvc.perform(get("/v1/operations/42"))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(r1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(42))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.vmIds[0]").value(101));

        MvcResult r2 = mockMvc.perform(get("/v1/operations").param("ids", "42,43"))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(r2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(42));

        MvcResult r3 = mockMvc.perform(get("/v1/operations").param("status", "RUNNING").param("resourceType", "VM"))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(r3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(42));
    }

    @Test
    public void longPollWakesUpWhenPollerMarksOperationTerminalAndRejectsOutOfBoundWaitSeconds() throws Exception {
        OperationVO running = new OperationVO();
        running.setId(88L);
        running.setStatus("RUNNING");
        OperationVO done = new OperationVO();
        done.setId(88L);
        done.setStatus("SUCCESS");
        AtomicReference<OperationVO> ref = new AtomicReference<OperationVO>(running);
        when(operationService.get(88L)).thenAnswer(inv -> ref.get());

        MvcResult asyncResult = mockMvc.perform(get("/v1/operations/88").param("waitSeconds", "30"))
                .andExpect(request().asyncStarted())
                .andReturn();

        ref.set(done);
        waitRegistry.notifyTerminal(88L);

        mockMvc.perform(asyncDispatch(asyncResult))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(88))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));

        // waitSeconds=31 超过上限 30 -> 400 INVALID_PARAM
        mockMvc.perform(get("/v1/operations/88").param("waitSeconds", "31"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));

        // 重复 ids=88,88 去重后按 1 个操作立即满足 waitFor=all
        when(operationService.listByIds(Collections.singletonList(88L))).thenReturn(Collections.singletonList(done));
        MvcResult dupRes = mockMvc.perform(get("/v1/operations")
                        .param("ids", "88,88")
                        .param("waitSeconds", "30")
                        .param("waitFor", "all"))
                .andExpect(request().asyncStarted())
                .andReturn();
        mockMvc.perform(asyncDispatch(dupRes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(88))
                .andExpect(jsonPath("$.data[0].status").value("SUCCESS"));
    }

    @Test
    public void batchQueryWithUnknownOperationIdReturns404WithoutWaiting() throws Exception {
        OperationVO op1 = new OperationVO();
        op1.setId(42L);
        op1.setAction("CREATE_VM");
        op1.setStatus("RUNNING");
        when(operationService.listByIds(Arrays.asList(42L, 43L)))
                .thenReturn(Collections.singletonList(op1));

        mockMvc.perform(get("/v1/operations").param("ids", "42,43").param("waitSeconds", "30"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value(containsString("43")));
    }

    @Test
    public void returns404OnUnknownIdAnd400OnInvalidIdsParam() throws Exception {
        when(operationService.get(999L)).thenThrow(new CpaException(ErrorCode.NOT_FOUND, "操作记录不存在: 999"));

        mockMvc.perform(get("/v1/operations/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(get("/v1/operations").param("ids", "1,abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));

        StringBuilder tooMany = new StringBuilder();
        for (int i = 1; i <= 51; i++) {
            if (i > 1) {
                tooMany.append(',');
            }
            tooMany.append(i);
        }
        mockMvc.perform(get("/v1/operations").param("ids", tooMany.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAM"));
    }
}
