package com.sohu.cache.web.controller;

import com.sohu.cache.entity.AppUser;
import com.sohu.cache.exception.CloudAdaptorException;
import com.sohu.cache.interceptor.ManageUserLoginInterceptor;
import com.sohu.cache.task.TaskService;
import com.sohu.cache.task.entity.TaskQueue;
import com.sohu.cache.web.service.CloudVmService;
import com.sohu.cache.web.service.UserLoginStatusService;
import com.sohu.cache.web.service.UserService;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanRequest;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanVO;
import com.sohu.cache.web.vo.cloud.CloudProviderVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.ProvisionPreview;
import com.sohu.cache.web.vo.cloud.SaveLaunchSettingRequest;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CloudVmManageController MockMvc 单元测试：验证 JSON GeneralResponse 输出、错误转换与管理员拦截器行为
 */
public class CloudVmManageControllerTest {

    private CloudVmService cloudVmService;
    private TaskService taskService;
    private UserLoginStatusService loginStatusService;
    private UserService userService;
    private MockMvc mockMvc;

    @Before
    public void setUp() {
        cloudVmService = mock(CloudVmService.class);
        taskService = mock(TaskService.class);
        loginStatusService = mock(UserLoginStatusService.class);
        userService = mock(UserService.class);

        CloudVmManageController controller = new CloudVmManageController();
        ReflectionTestUtils.setField(controller, "cloudVmService", cloudVmService);
        ReflectionTestUtils.setField(controller, "taskService", taskService);
        ReflectionTestUtils.setField(controller, "userLoginStatusService", loginStatusService);
        ReflectionTestUtils.setField(controller, "userService", userService);

        AppUser admin = new AppUser();
        admin.setName("admin");
        admin.setType(0);
        when(loginStatusService.getUserNameFromLoginStatus(any(HttpServletRequest.class))).thenReturn("admin");
        when(userService.getByName("admin")).thenReturn(admin);

        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    public void providersPreviewProvisionPlanDeployAndReleaseReturnGeneralResponse() throws Exception {
        CloudProviderVO p = new CloudProviderVO();
        p.setCode("docker");
        p.setName("本地Docker(开发)");
        when(cloudVmService.listProviders()).thenReturn(Collections.singletonList(p));

        mockMvc.perform(get("/manage/cloudVm/providers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].code").value("docker"));

        ProvisionPreview preview = new ProvisionPreview();
        preview.setRoomName("docker-devnet-1");
        when(cloudVmService.preview(any(CreateCloudVmRequest.class))).thenReturn(preview);

        mockMvc.perform(post("/manage/cloudVm/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.roomName").value("docker-devnet-1"));

        when(cloudVmService.submitProvisionTask(any(CreateCloudVmRequest.class), eq("admin"))).thenReturn(5001L);
        mockMvc.perform(post("/manage/cloudVm/provision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\",\"vpcId\":\"vpc-local\",\"subnetId\":\"subnet-devnet\",\"count\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.taskId").value(5001));

        CloudDeployPlanVO plan = new CloudDeployPlanVO();
        when(cloudVmService.planDeploy(any(CloudDeployPlanRequest.class))).thenReturn(plan);
        mockMvc.perform(post("/manage/cloudVm/planDeploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"topology\":\"SENTINEL\",\"primaryZoneId\":\"devnet-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        when(cloudVmService.submitReleaseTask(eq(Arrays.asList(11L, 12L)), eq(false), eq("admin"))).thenReturn(5002L);
        mockMvc.perform(post("/manage/cloudVm/release")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vmIds\":[11,12],\"force\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.taskId").value(5002));

        TaskQueue tq = new TaskQueue();
        tq.setId(5001L);
        tq.setStatus(4);
        when(taskService.getTaskQueueById(5001L)).thenReturn(tq);
        mockMvc.perform(get("/manage/cloudVm/task").param("taskId", "5001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(5001));
    }

    @Test
    public void adaptorExceptionConvertsToGeneralResponseErrorWithData() throws Exception {
        when(cloudVmService.registerToHostPool(11L, 0))
                .thenThrow(new CloudAdaptorException(409, "CONFLICT", "SSH登录失败",
                        Collections.<String, Object>singletonMap("ip", "10.228.0.11")));

        mockMvc.perform(post("/manage/cloudVm/register").param("vmId", "11").param("useType", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("SSH登录失败"))
                .andExpect(jsonPath("$.data.ip").value("10.228.0.11"));
    }

    @Test
    public void releaseParsesQueryParamRejectsNullBodyElementAndTaskReturns404() throws Exception {
        when(cloudVmService.submitReleaseTask(eq(Arrays.asList(21L, 22L)), eq(true), eq("admin"))).thenReturn(6001L);
        mockMvc.perform(post("/manage/cloudVm/release").param("vmIds", "21, 22").param("force", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.taskId").value(6001));

        mockMvc.perform(post("/manage/cloudVm/release")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vmIds\":[11,null]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(400));

        when(taskService.getTaskQueueById(9999L)).thenReturn(null);
        mockMvc.perform(get("/manage/cloudVm/task").param("taskId", "9999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    public void registerReturnsUpdatedVmVo() throws Exception {
        CloudVmVO vm = new CloudVmVO();
        vm.setId(11L);
        vm.setHostPoolStatus("REGISTERED");
        when(cloudVmService.registerToHostPool(11L, 0)).thenReturn(vm);

        mockMvc.perform(post("/manage/cloudVm/register").param("vmId", "11").param("useType", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.hostPoolStatus").value("REGISTERED"));
    }

    @Test
    public void saveLaunchSettingsPassesTargetVpcIdFromRequestBody() throws Exception {
        when(cloudVmService.saveLaunchSettings(any(SaveLaunchSettingRequest.class))).thenReturn(null);

        mockMvc.perform(post("/manage/cloudVm/launchSettings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":1,\"regionId\":\"local\",\"subnetId\":\"subnet-peer-1\",\"vpcId\":\"vpc-peer-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<SaveLaunchSettingRequest> captor = ArgumentCaptor.forClass(SaveLaunchSettingRequest.class);
        verify(cloudVmService).saveLaunchSettings(captor.capture());
        assertEquals("vpc-peer-1", captor.getValue().getVpcId());
    }

    @Test
    public void unauthenticatedRequestRedirectedByManageUserLoginInterceptor() throws Exception {
        ManageUserLoginInterceptor interceptor = new ManageUserLoginInterceptor();
        UserLoginStatusService anonLogin = mock(UserLoginStatusService.class);
        UserService anonUser = mock(UserService.class);
        when(anonLogin.getUserNameFromLoginStatus(any(HttpServletRequest.class))).thenReturn(null);
        when(anonLogin.getRedirectUrl(any(HttpServletRequest.class))).thenReturn("/manage/login");
        ReflectionTestUtils.setField(interceptor, "userLoginStatusService", anonLogin);
        ReflectionTestUtils.setField(interceptor, "userService", anonUser);

        CloudVmManageController controller = new CloudVmManageController();
        ReflectionTestUtils.setField(controller, "cloudVmService", cloudVmService);

        MockMvc securedMvc = MockMvcBuilders.standaloneSetup(controller)
                .addInterceptors(interceptor)
                .build();

        securedMvc.perform(get("/manage/cloudVm/list"))
                .andExpect(status().is3xxRedirection());
    }
}
