package com.sohu.cache.web.controller;

import com.alibaba.fastjson.JSON;
import com.sohu.cache.entity.AppUser;
import com.sohu.cache.exception.CloudAdaptorException;
import com.sohu.cache.task.TaskService;
import com.sohu.cache.task.entity.TaskQueue;
import com.sohu.cache.task.entity.TaskStepFlow;
import com.sohu.cache.web.service.CloudVmService;
import com.sohu.cache.web.vo.GeneralResponse;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanRequest;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.SaveLaunchSettingRequest;
import lombok.Data;
import org.apache.commons.lang.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 云主机管理后端 JSON 接口（管理员登录受 ManageUserLoginInterceptor 保护，integration §8）
 */
@Controller
@RequestMapping("manage/cloudVm")
public class CloudVmManageController extends BaseController {

    @Autowired
    private CloudVmService cloudVmService;

    @Autowired
    private TaskService taskService;

    @RequestMapping(value = "/providers", method = RequestMethod.GET)
    public void providers(HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listProviders());
    }

    @RequestMapping(value = "/credentials", method = RequestMethod.GET)
    public void credentials(@RequestParam(required = false) String providerCode,
                            HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listCredentials(providerCode));
    }

    @RequestMapping(value = "/regions", method = RequestMethod.GET)
    public void regions(@RequestParam Long credentialId, HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listRegions(credentialId));
    }

    @RequestMapping(value = "/zones", method = RequestMethod.GET)
    public void zones(@RequestParam Long credentialId,
                      @RequestParam String regionId,
                      HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listZones(credentialId, regionId));
    }

    @RequestMapping(value = "/specs", method = RequestMethod.GET)
    public void specs(@RequestParam Long credentialId,
                      @RequestParam String regionId,
                      @RequestParam(required = false) String zoneId,
                      HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listInstanceSpecs(credentialId, regionId, zoneId));
    }

    @RequestMapping(value = "/images", method = RequestMethod.GET)
    public void images(@RequestParam Long credentialId,
                       @RequestParam String regionId,
                       @RequestParam(required = false) String osType,
                       HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listImages(credentialId, regionId, osType));
    }

    @RequestMapping(value = "/launchSettings", method = RequestMethod.GET)
    public void getLaunchSettings(@RequestParam Long credentialId,
                                  @RequestParam String regionId,
                                  @RequestParam(required = false) String roleScope,
                                  HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.getLaunchSettings(credentialId, regionId, roleScope));
    }

    @RequestMapping(value = "/launchSettings", method = RequestMethod.POST)
    public void saveLaunchSettings(@RequestBody SaveLaunchSettingRequest req,
                                   HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.saveLaunchSettings(req));
    }

    @RequestMapping(value = "/vpcs", method = RequestMethod.GET)
    public void vpcs(@RequestParam(required = false) Long credentialId,
                     @RequestParam(required = false) String regionId,
                     @RequestParam(required = false) String vpcId,
                     @RequestParam(defaultValue = "1") int page,
                     @RequestParam(defaultValue = "20") int size,
                     HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listVpcs(credentialId, regionId, vpcId, page, size));
    }

    @RequestMapping(value = "/subnets", method = RequestMethod.GET)
    public void subnets(@RequestParam(required = false) Long credentialId,
                        @RequestParam(required = false) String regionId,
                        @RequestParam(required = false) String vpcId,
                        @RequestParam(required = false) String zoneId,
                        @RequestParam(defaultValue = "1") int page,
                        @RequestParam(defaultValue = "20") int size,
                        HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listSubnets(credentialId, regionId, vpcId, zoneId, page, size));
    }

    @RequestMapping(value = "/list", method = RequestMethod.GET)
    public void list(@RequestParam(required = false) Long credentialId,
                     @RequestParam(required = false) String regionId,
                     @RequestParam(required = false) String zoneId,
                     @RequestParam(required = false) String placementRole,
                     @RequestParam(required = false) String status,
                     @RequestParam(required = false) String ip,
                     @RequestParam(defaultValue = "1") int page,
                     @RequestParam(defaultValue = "20") int size,
                     @RequestParam(defaultValue = "false") boolean sync,
                     HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.listVms(
                credentialId, regionId, zoneId, placementRole, status, ip, page, size, sync));
    }

    @RequestMapping(value = "/detail", method = RequestMethod.GET)
    public void detail(@RequestParam Long vmId,
                       @RequestParam(defaultValue = "false") boolean refresh,
                       HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.getVm(vmId, refresh));
    }

    @RequestMapping(value = "/preview", method = RequestMethod.POST)
    public void preview(@RequestBody CreateCloudVmRequest req, HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.preview(req));
    }

    @RequestMapping(value = "/provision", method = RequestMethod.POST)
    public void provision(@RequestBody CreateCloudVmRequest req,
                          HttpServletRequest request,
                          HttpServletResponse response) {
        executeJson(response, () -> {
            long taskId = cloudVmService.submitProvisionTask(req, currentUserName(request));
            return Collections.<String, Object>singletonMap("taskId", taskId);
        });
    }

    @RequestMapping(value = "/planDeploy", method = RequestMethod.POST)
    public void planDeploy(@RequestBody CloudDeployPlanRequest req, HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.planDeploy(req));
    }

    @RequestMapping(value = "/register", method = RequestMethod.POST)
    public void register(@RequestParam Long vmId,
                         @RequestParam(required = false) Integer useType,
                         HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.registerToHostPool(vmId, useType));
    }

    @RequestMapping(value = "/unregister", method = RequestMethod.POST)
    public void unregister(@RequestParam Long vmId, HttpServletResponse response) {
        executeJson(response, () -> {
            cloudVmService.unregisterFromHostPool(vmId);
            return Collections.<String, Object>singletonMap("vmId", vmId);
        });
    }

    @RequestMapping(value = "/release", method = RequestMethod.POST)
    public void release(@RequestBody(required = false) ReleaseCloudVmRequest body,
                        @RequestParam(required = false) String vmIds,
                        @RequestParam(defaultValue = "false") boolean force,
                        HttpServletRequest request,
                        HttpServletResponse response) {
        executeJson(response, () -> {
            List<Long> targetIds = new ArrayList<Long>();
            boolean effectiveForce = force;
            if (body != null && body.getVmIds() != null && !body.getVmIds().isEmpty()) {
                for (Long id : body.getVmIds()) {
                    if (id == null) {
                        throw new CloudAdaptorException(400, "INVALID_PARAM", "vmIds 中不能包含空元素");
                    }
                    targetIds.add(id);
                }
                effectiveForce = body.isForce();
            } else if (StringUtils.isNotBlank(vmIds)) {
                for (String part : vmIds.split(",")) {
                    String trimmed = part.trim();
                    if (!trimmed.isEmpty()) {
                        try {
                            targetIds.add(Long.valueOf(trimmed));
                        } catch (NumberFormatException ex) {
                            throw new CloudAdaptorException(400, "INVALID_PARAM", "无效的 vmId: " + trimmed);
                        }
                    }
                }
            }
            long taskId = cloudVmService.submitReleaseTask(targetIds, effectiveForce, currentUserName(request));
            return Collections.<String, Object>singletonMap("taskId", taskId);
        });
    }

    @RequestMapping(value = "/operation", method = RequestMethod.GET)
    public void operation(@RequestParam Long operationId,
                          @RequestParam(defaultValue = "0") int waitSeconds,
                          HttpServletResponse response) {
        executeJson(response, () -> cloudVmService.getOperation(operationId, waitSeconds));
    }

    @RequestMapping(value = "/task", method = RequestMethod.GET)
    public void task(@RequestParam Long taskId, HttpServletResponse response) {
        executeJson(response, () -> {
            TaskQueue queue = taskService.getTaskQueueById(taskId);
            if (queue == null) {
                throw new CloudAdaptorException(404, "NOT_FOUND", "任务不存在: " + taskId);
            }
            List<TaskStepFlow> steps = taskService.getTaskStepFlowList(taskId);
            if (steps != null) {
                queue.setTaskStepFlowList(steps);
            }
            // TaskQueue 的日期 getter 在字段为 null 时会触发 clone() NPE，这里显式组装安全视图
            Map<String, Object> view = new LinkedHashMap<String, Object>();
            view.put("id", queue.getId());
            view.put("appId", queue.getAppId());
            view.put("className", queue.getClassName());
            view.put("status", queue.getStatus());
            view.put("statusDesc", queue.getStatusDesc());
            view.put("progress", queue.getProgress());
            view.put("importantInfo", queue.getImportantInfo());
            view.put("errorMsg", queue.getErrorMsg());
            List<Map<String, Object>> stepViews = new ArrayList<Map<String, Object>>();
            if (steps != null) {
                for (TaskStepFlow step : steps) {
                    Map<String, Object> sv = new LinkedHashMap<String, Object>();
                    sv.put("id", step.getId());
                    sv.put("stepName", step.getStepName());
                    sv.put("status", step.getStatus());
                    sv.put("statusDesc", step.getStatusDesc());
                    sv.put("costSeconds", step.getCostSeconds());
                    stepViews.add(sv);
                }
            }
            view.put("steps", stepViews);
            return view;
        });
    }

    private <T> void executeJson(HttpServletResponse response, Supplier<T> action) {
        GeneralResponse<?> result;
        try {
            result = GeneralResponse.ok(action.get());
        } catch (CloudAdaptorException ex) {
            logger.warn("云主机接口业务异常: status={}, code={}, message={}", ex.getHttpStatus(), ex.getCode(), ex.getMessage());
            result = new GeneralResponse<Object>(false, ex.getHttpStatus(), ex.getMessage(), ex.getData());
        } catch (Exception ex) {
            logger.error("云主机接口系统异常", ex);
            result = GeneralResponse.error(500, ex.getMessage() != null ? ex.getMessage() : "系统内部错误");
        }
        sendMessage(response, JSON.toJSONString(result));
    }

    private String currentUserName(HttpServletRequest request) {
        try {
            AppUser user = getUserInfo(request);
            if (user != null && StringUtils.isNotBlank(user.getName())) {
                return user.getName();
            }
        } catch (Exception ignored) {
            // 测试或无登录上下文回退
        }
        return "admin";
    }

    @Data
    public static class ReleaseCloudVmRequest {
        private List<Long> vmIds;
        private boolean force = false;
    }
}
