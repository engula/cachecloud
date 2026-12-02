package com.sohu.cache.task.tasks.cloud;

import com.alibaba.fastjson.JSON;
import com.sohu.cache.ssh.SSHService;
import com.sohu.cache.ssh.SSHTemplate;
import com.sohu.cache.task.TaskService;
import com.sohu.cache.task.constant.TaskConstants;
import com.sohu.cache.task.constant.TaskStepFlowEnum.TaskFlowStatusEnum;
import com.sohu.cache.web.service.CloudVmService;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.CreateVmResult;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CloudVmProvisionTask 单元测试：覆盖 6 步完整流程、checkSsh 失败后断点续跑、已注册 IP 跳过幂等
 */
public class CloudVmProvisionTaskTest {

    private CloudVmService cloudVmService;
    private SSHService sshService;
    private CloudVmProvisionTask task;

    @Before
    public void setUp() {
        cloudVmService = mock(CloudVmService.class);
        sshService = mock(SSHService.class);
        task = new CloudVmProvisionTask();
        ReflectionTestUtils.setField(task, "cloudVmService", cloudVmService);
        ReflectionTestUtils.setField(task, "sshService", sshService);
        task.setPollSleepSeconds(0);
        task.setSshRetrySleepSeconds(0);
        task.setSshMaxAttempts(2);
    }

    @Test
    public void executesAllSixStepsAndResumesFromCheckSshWithoutReProvisioning() throws Exception {
        CreateCloudVmRequest req = new CreateCloudVmRequest();
        req.setCredentialId(1L);
        req.setRegionId("local");
        req.setVpcId("vpc-local");
        req.setSubnetId("subnet-devnet");
        req.setImageId("cpa-dev-vm:ubuntu-22.04");
        req.setCount(2);
        req.setUseType(0);

        Map<String, Object> paramMap = new HashMap<String, Object>();
        paramMap.put(TaskConstants.TASK_ID_KEY, 1001L);
        paramMap.put(TaskConstants.CLOUD_VM_REQUEST_KEY, JSON.toJSONString(req));
        task.setParamMap(paramMap);

        assertEquals(Arrays.asList("init", "submitProvision", "waitOperation", "checkSsh", "registerMachine", "showResult"),
                task.getTaskSteps());

        CreateVmResult createRes = new CreateVmResult();
        createRes.setOperationId(77L);
        createRes.setVmIds(Arrays.asList(11L, 12L));
        when(cloudVmService.provision(any(CreateCloudVmRequest.class))).thenReturn(createRes);

        CloudOperationVO running = new CloudOperationVO();
        running.setId(77L);
        running.setStatus("RUNNING");
        CloudOperationVO success = new CloudOperationVO();
        success.setId(77L);
        success.setStatus("SUCCESS");
        when(cloudVmService.getOperation(eq(77L), anyInt())).thenReturn(running, success);

        CloudVmVO vm1 = vm(11L, "10.228.0.11");
        CloudVmVO vm2 = vm(12L, "10.228.0.12");
        when(cloudVmService.getVm(11L, true)).thenReturn(vm1);
        when(cloudVmService.getVm(12L, true)).thenReturn(vm2);

        // 1) 首次执行：init -> submitProvision -> waitOperation 成功，checkSsh 失败 ABORT
        when(sshService.executeWithResult("10.228.0.11", "ls / | wc -l"))
                .thenReturn(new SSHTemplate.Result(true, "20"));
        when(sshService.executeWithResult("10.228.0.12", "ls / | wc -l"))
                .thenReturn(new SSHTemplate.Result(false, "timeout"));

        assertEquals(TaskFlowStatusEnum.SUCCESS, task.init());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.submitProvision());
        assertEquals(TaskFlowStatusEnum.SUCCESS, task.waitOperation());
        assertEquals(TaskFlowStatusEnum.ABORT, task.checkSsh());

        // 2) 模拟任务重试：重新反序列化 paramMap，init 后跳过已成功的 submitProvision（即使被调用也因 operationId 已存在而幂等跳过）
        @SuppressWarnings("unchecked")
        Map<String, Object> rehydrated = JSON.parseObject(JSON.toJSONString(paramMap), Map.class);
        CloudVmProvisionTask retryTask = new CloudVmProvisionTask();
        ReflectionTestUtils.setField(retryTask, "cloudVmService", cloudVmService);
        ReflectionTestUtils.setField(retryTask, "sshService", sshService);
        retryTask.setPollSleepSeconds(0);
        retryTask.setSshRetrySleepSeconds(0);
        retryTask.setSshMaxAttempts(2);
        retryTask.setParamMap(rehydrated);

        when(sshService.executeWithResult("10.228.0.12", "ls / | wc -l"))
                .thenReturn(new SSHTemplate.Result(true, "20"));
        when(cloudVmService.registerToHostPool(11L, 0)).thenReturn(vm1);
        when(cloudVmService.registerToHostPool(12L, 0)).thenReturn(vm2);

        assertEquals(TaskFlowStatusEnum.SUCCESS, retryTask.init());
        assertEquals(TaskFlowStatusEnum.SUCCESS, retryTask.submitProvision());
        assertEquals(TaskFlowStatusEnum.SUCCESS, retryTask.checkSsh());
        assertEquals(TaskFlowStatusEnum.SUCCESS, retryTask.registerMachine());
        assertEquals(TaskFlowStatusEnum.SUCCESS, retryTask.showResult());

        // provision 只应被调用 1 次（续跑不重复创建）
        verify(cloudVmService, times(1)).provision(any(CreateCloudVmRequest.class));
        verify(cloudVmService).registerToHostPool(11L, 0);
        verify(cloudVmService).registerToHostPool(12L, 0);
    }

    @Test
    public void waitOperationAbortsOnFailedCloudOperation() {
        Map<String, Object> paramMap = new HashMap<String, Object>();
        paramMap.put(TaskConstants.TASK_ID_KEY, 1002L);
        paramMap.put(TaskConstants.CLOUD_VM_REQUEST_KEY, "{\"credentialId\":1,\"regionId\":\"local\"}");
        paramMap.put(TaskConstants.CLOUD_VM_OPERATION_ID_KEY, 88L);
        task.setParamMap(paramMap);

        CloudOperationVO failed = new CloudOperationVO();
        failed.setId(88L);
        failed.setStatus("FAILED");
        failed.setErrorMessage("镜像不存在");
        when(cloudVmService.getOperation(eq(88L), anyInt())).thenReturn(failed);

        assertEquals(TaskFlowStatusEnum.SUCCESS, task.init());
        assertEquals(TaskFlowStatusEnum.ABORT, task.waitOperation());
        verify(cloudVmService, never()).registerToHostPool(any(Long.class), any());
    }

    @Test
    public void registerMachinePersistsPartialProgressOnMidLoopAbortAndShowResultToleratesGetVmError() {
        TaskService taskService = mock(TaskService.class);
        ReflectionTestUtils.setField(task, "taskService", taskService);

        Map<String, Object> paramMap = new HashMap<String, Object>();
        paramMap.put(TaskConstants.TASK_ID_KEY, 1003L);
        paramMap.put(TaskConstants.CLOUD_VM_REQUEST_KEY, "{\"credentialId\":1,\"regionId\":\"local\",\"useType\":0}");
        paramMap.put(TaskConstants.CLOUD_VM_OPERATION_ID_KEY, 77L);
        paramMap.put(TaskConstants.CLOUD_VM_IDS_KEY, Arrays.asList(11L, 12L));
        task.setParamMap(paramMap);

        CloudVmVO vm1 = vm(11L, "10.228.0.11");
        CloudVmVO vm2 = vm(12L, "10.228.0.12");
        when(cloudVmService.getVm(11L, true)).thenReturn(vm1);
        when(cloudVmService.getVm(12L, true)).thenReturn(vm2);
        when(cloudVmService.registerToHostPool(11L, 0)).thenReturn(vm1);
        when(cloudVmService.registerToHostPool(12L, 0))
                .thenThrow(new RuntimeException("temp failure"))
                .thenReturn(vm2);

        assertEquals(TaskFlowStatusEnum.SUCCESS, task.init());
        assertEquals(TaskFlowStatusEnum.ABORT, task.registerMachine());

        // 中途 ABORT 前已立即将第一台已注册 IP 持久化至 task_queue.param
        ArgumentCaptor<String> paramCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskService, times(1)).updateParam(eq(1003L), paramCaptor.capture());
        String persistedJson = paramCaptor.getValue();

        // 使用持久化后的参数重试：只注册第二台，不重复注册第一台
        @SuppressWarnings("unchecked")
        Map<String, Object> resumedMap = JSON.parseObject(persistedJson, Map.class);
        CloudVmProvisionTask resumed = new CloudVmProvisionTask();
        ReflectionTestUtils.setField(resumed, "cloudVmService", cloudVmService);
        ReflectionTestUtils.setField(resumed, "sshService", sshService);
        ReflectionTestUtils.setField(resumed, "taskService", taskService);
        resumed.setParamMap(resumedMap);

        when(cloudVmService.getVm(11L, false)).thenThrow(new RuntimeException("adaptor blip"));
        when(cloudVmService.getVm(12L, false)).thenReturn(vm2);

        assertEquals(TaskFlowStatusEnum.SUCCESS, resumed.init());
        assertEquals(TaskFlowStatusEnum.SUCCESS, resumed.registerMachine());
        assertEquals(TaskFlowStatusEnum.SUCCESS, resumed.showResult());
        verify(cloudVmService, times(1)).registerToHostPool(11L, 0);
        verify(cloudVmService, times(2)).registerToHostPool(12L, 0);
    }

    private CloudVmVO vm(Long id, String ip) {
        CloudVmVO v = new CloudVmVO();
        v.setId(id);
        v.setPrivateIp(ip);
        v.setStatus("RUNNING");
        v.setCpu(2);
        v.setMemoryGb(4);
        v.setDiskGb(40);
        v.setZoneId("devnet-1");
        return v;
    }
}
