package com.sohu.cache.task.tasks.cloud;

import com.alibaba.fastjson.JSON;
import com.sohu.cache.entity.InstanceInfo;
import com.sohu.cache.entity.MachineInfo;
import com.sohu.cache.machine.MachineCenter;
import com.sohu.cache.task.TaskService;
import com.sohu.cache.task.constant.TaskConstants;
import com.sohu.cache.task.constant.TaskStepFlowEnum.TaskFlowStatusEnum;
import com.sohu.cache.web.service.CloudVmService;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CloudVmReleaseTask 单元测试：覆盖存在实例时中止、注销后销毁并等待操作完成与续跑幂等
 */
public class CloudVmReleaseTaskTest {

    private CloudVmService cloudVmService;
    private MachineCenter machineCenter;
    private CloudVmReleaseTask task;

    @Before
    public void setUp() {
        cloudVmService = mock(CloudVmService.class);
        machineCenter = mock(MachineCenter.class);
        task = new CloudVmReleaseTask();
        ReflectionTestUtils.setField(task, "cloudVmService", cloudVmService);
        ReflectionTestUtils.setField(task, "machineCenter", machineCenter);
        task.setPollSleepSeconds(0);
    }

    @Test
    public void checkNoInstancesAbortsWhileRedisInstanceExists() {
        Map<String, Object> paramMap = new HashMap<String, Object>();
        paramMap.put(TaskConstants.TASK_ID_KEY, 2001L);
        paramMap.put(TaskConstants.CLOUD_VM_IDS_KEY, Collections.singletonList(11L));
        paramMap.put(TaskConstants.CLOUD_VM_FORCE_KEY, true);
        task.setParamMap(paramMap);

        CloudVmVO vm = vm(11L, "10.228.0.11", 1);
        MachineInfo machine = new MachineInfo();
        machine.setIp("10.228.0.11");
        when(cloudVmService.getVm(11L, false)).thenReturn(vm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(machine);
        when(machineCenter.getMachineInstanceInfo("10.228.0.11"))
                .thenReturn(Collections.singletonList(new InstanceInfo()));

        assertEquals(TaskFlowStatusEnum.SUCCESS, task.init());
        assertEquals(TaskFlowStatusEnum.ABORT, task.checkNoInstances());
        verify(cloudVmService, never()).unregisterFromHostPool(anyLong());
        verify(cloudVmService, never()).deleteVm(anyLong(), anyBoolean());
    }

    @Test
    public void unregistersDeletesManagedVmAndWaitsForSuccess() {
        Map<String, Object> paramMap = new HashMap<String, Object>();
        paramMap.put(TaskConstants.TASK_ID_KEY, 2002L);
        paramMap.put(TaskConstants.CLOUD_VM_IDS_KEY, Arrays.asList(11L, 12L));
        paramMap.put(TaskConstants.CLOUD_VM_FORCE_KEY, false);
        task.setParamMap(paramMap);

        CloudVmVO managedVm = vm(11L, "10.228.0.11", 1);
        CloudVmVO adoptedVm = vm(12L, "10.228.0.12", 0); // 非托管 VM 仅注销不调用 deleteVm
        when(cloudVmService.getVm(11L, false)).thenReturn(managedVm);
        when(cloudVmService.getVm(12L, false)).thenReturn(adoptedVm);
        when(machineCenter.getMachineInfoByIp("10.228.0.11")).thenReturn(null);
        when(machineCenter.getMachineInfoByIp("10.228.0.12")).thenReturn(null);

        CloudOperationVO delOp = new CloudOperationVO();
        delOp.setId(91L);
        delOp.setStatus("RUNNING");
        when(cloudVmService.deleteVm(11L, false)).thenReturn(delOp);

        CloudOperationVO doneOp = new CloudOperationVO();
        doneOp.setId(91L);
        doneOp.setStatus("SUCCESS");
        when(cloudVmService.waitOperations(anyList(), anyInt(), anyString()))
                .thenReturn(Collections.singletonList(doneOp));

        assertEquals(Arrays.asList("init", "checkNoInstances", "unregisterMachine", "deleteVm", "waitOperation", "showResult"),
                task.getTaskSteps());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.init());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.checkNoInstances());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.unregisterMachine());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.deleteVm());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.waitOperation());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.showResult());

        verify(cloudVmService).unregisterFromHostPool(11L);
        verify(cloudVmService).unregisterFromHostPool(12L);
        verify(cloudVmService).deleteVm(11L, false);
        verify(cloudVmService, never()).deleteVm(12L, false);

        // 验证 paramMap 可被 FastJSON 正常重序列化
        String serialized = JSON.toJSONString(paramMap);
        assertEquals(true, serialized.contains("91"));
    }

    @Test
    public void midLoopAbortPersistsProgressForUnregisterAndDeleteAndWaitAbortsOnFailed() {
        TaskService taskService = mock(TaskService.class);
        ReflectionTestUtils.setField(task, "taskService", taskService);

        Map<String, Object> paramMap = new HashMap<String, Object>();
        paramMap.put(TaskConstants.TASK_ID_KEY, 2003L);
        paramMap.put(TaskConstants.CLOUD_VM_IDS_KEY, Arrays.asList(11L, 12L));
        paramMap.put(TaskConstants.CLOUD_VM_FORCE_KEY, false);
        task.setParamMap(paramMap);

        doNothing().when(cloudVmService).unregisterFromHostPool(11L);
        doThrow(new RuntimeException("unregister err")).when(cloudVmService).unregisterFromHostPool(12L);

        assertEquals(TaskFlowStatusEnum.SUCCESS, task.init());
        assertEquals(TaskFlowStatusEnum.ABORT, task.unregisterMachine());

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(taskService, times(1)).updateParam(eq(2003L), captor.capture());

        // 从持久化参数续跑 unregisterMachine：跳过 vmId=11，只注销 vmId=12
        @SuppressWarnings("unchecked")
        Map<String, Object> afterUnregAbort = JSON.parseObject(captor.getValue(), Map.class);
        CloudVmReleaseTask resumed = new CloudVmReleaseTask();
        ReflectionTestUtils.setField(resumed, "cloudVmService", cloudVmService);
        ReflectionTestUtils.setField(resumed, "machineCenter", machineCenter);
        ReflectionTestUtils.setField(resumed, "taskService", taskService);
        resumed.setPollSleepSeconds(0);
        resumed.setParamMap(afterUnregAbort);

        doNothing().when(cloudVmService).unregisterFromHostPool(12L);
        assertEquals(TaskFlowStatusEnum.SUCCESS, resumed.init());
        assertEquals(TaskFlowStatusEnum.SUCCESS, resumed.unregisterMachine());
        verify(cloudVmService, times(1)).unregisterFromHostPool(11L);

        // deleteVm 中途失败：vmId=11 已持久化 deletedVmIds 与 operationIds=[91]，续跑不重复调用 deleteVm(11)
        when(cloudVmService.getVm(11L, false)).thenReturn(vm(11L, "10.228.0.11", 1));
        when(cloudVmService.getVm(12L, false)).thenReturn(vm(12L, "10.228.0.12", 1));
        CloudOperationVO op1 = new CloudOperationVO();
        op1.setId(91L);
        op1.setStatus("RUNNING");
        CloudOperationVO op2 = new CloudOperationVO();
        op2.setId(92L);
        op2.setStatus("RUNNING");
        when(cloudVmService.deleteVm(11L, false)).thenReturn(op1);
        when(cloudVmService.deleteVm(12L, false))
                .thenThrow(new RuntimeException("cloud api error"))
                .thenReturn(op2);

        assertEquals(TaskFlowStatusEnum.ABORT, resumed.deleteVm());
        verify(taskService, times(3)).updateParam(eq(2003L), captor.capture());
        String afterDelAbortJson = captor.getValue();

        @SuppressWarnings("unchecked")
        Map<String, Object> afterDelAbort = JSON.parseObject(afterDelAbortJson, Map.class);
        CloudVmReleaseTask resumed2 = new CloudVmReleaseTask();
        ReflectionTestUtils.setField(resumed2, "cloudVmService", cloudVmService);
        ReflectionTestUtils.setField(resumed2, "machineCenter", machineCenter);
        ReflectionTestUtils.setField(resumed2, "taskService", taskService);
        resumed2.setPollSleepSeconds(0);
        resumed2.setParamMap(afterDelAbort);

        assertEquals(TaskFlowStatusEnum.SUCCESS, resumed2.init());
        assertEquals(TaskFlowStatusEnum.SUCCESS, resumed2.deleteVm());
        verify(cloudVmService, times(1)).deleteVm(11L, false);

        // waitOperation 遇到 FAILED 操作返回 ABORT
        CloudOperationVO failedOp = new CloudOperationVO();
        failedOp.setId(92L);
        failedOp.setStatus("FAILED");
        failedOp.setErrorMessage("delete rejected");
        when(cloudVmService.waitOperations(eq(Arrays.asList(91L, 92L)), anyInt(), anyString()))
                .thenReturn(Arrays.asList(op1, failedOp));
        assertEquals(TaskFlowStatusEnum.ABORT, resumed2.waitOperation());
    }

    private CloudVmVO vm(Long id, String ip, int managed) {
        CloudVmVO v = new CloudVmVO();
        v.setId(id);
        v.setPrivateIp(ip);
        v.setManaged(managed);
        v.setStatus("RUNNING");
        return v;
    }
}
