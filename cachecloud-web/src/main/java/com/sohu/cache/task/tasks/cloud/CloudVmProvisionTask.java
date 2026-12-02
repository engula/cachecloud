package com.sohu.cache.task.tasks.cloud;

import com.alibaba.fastjson.JSON;
import com.sohu.cache.task.BaseTask;
import com.sohu.cache.task.constant.TaskConstants;
import com.sohu.cache.task.constant.TaskStepFlowEnum.TaskFlowStatusEnum;
import com.sohu.cache.web.service.CloudVmService;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.CreateVmResult;
import org.apache.commons.lang.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.springframework.beans.factory.config.ConfigurableBeanFactory.SCOPE_PROTOTYPE;

/**
 * 云主机开通并注册入主机池的异步任务（6 步可断点续跑，integration §4.5）
 */
@Component("CloudVmProvisionTask")
@Scope(SCOPE_PROTOTYPE)
public class CloudVmProvisionTask extends BaseTask {

    @Autowired
    private CloudVmService cloudVmService;

    private CreateCloudVmRequest request;
    private Long operationId;
    private List<Long> vmIds;
    private Set<String> registeredIps;

    private int pollSleepSeconds = 2;
    private int sshRetrySleepSeconds = 10;
    private int sshMaxAttempts = 10;

    void setPollSleepSeconds(int pollSleepSeconds) {
        this.pollSleepSeconds = Math.max(0, pollSleepSeconds);
    }

    void setSshRetrySleepSeconds(int sshRetrySleepSeconds) {
        this.sshRetrySleepSeconds = Math.max(0, sshRetrySleepSeconds);
    }

    void setSshMaxAttempts(int sshMaxAttempts) {
        this.sshMaxAttempts = Math.max(1, sshMaxAttempts);
    }

    @Override
    public List<String> getTaskSteps() {
        return Arrays.asList(
                TaskConstants.INIT_METHOD_KEY,
                "submitProvision",
                "waitOperation",
                "checkSsh",
                "registerMachine",
                "showResult"
        );
    }

    @Override
    public TaskFlowStatusEnum init() {
        super.init();
        Object rawReq = paramMap.get(TaskConstants.CLOUD_VM_REQUEST_KEY);
        if (rawReq == null) {
            logger.error(marker, "task {} 缺少云主机开通请求参数 {}", taskId, TaskConstants.CLOUD_VM_REQUEST_KEY);
            return TaskFlowStatusEnum.ABORT;
        }
        String reqJson = (rawReq instanceof String) ? (String) rawReq : JSON.toJSONString(rawReq);
        this.request = JSON.parseObject(reqJson, CreateCloudVmRequest.class);
        if (this.request == null || this.request.getCredentialId() == null || StringUtils.isBlank(this.request.getRegionId())) {
            logger.error(marker, "task {} 云主机开通请求参数无效: {}", taskId, reqJson);
            return TaskFlowStatusEnum.ABORT;
        }

        this.operationId = toLong(paramMap.get(TaskConstants.CLOUD_VM_OPERATION_ID_KEY));
        this.vmIds = toLongList(paramMap.get(TaskConstants.CLOUD_VM_IDS_KEY));
        this.registeredIps = toStringSet(paramMap.get(TaskConstants.CLOUD_VM_REGISTERED_IPS_KEY));
        logger.info(marker, "task {} init 完成: credentialId={}, region={}, count={}, resumeOpId={}, resumeVmIds={}",
                taskId, request.getCredentialId(), request.getRegionId(), request.getCount(), operationId, vmIds);
        return TaskFlowStatusEnum.SUCCESS;
    }

    public TaskFlowStatusEnum submitProvision() {
        if (operationId != null) {
            logger.info(marker, "task {} 检测到已提交操作 operationId={}，跳过重复创建", taskId, operationId);
            return TaskFlowStatusEnum.SUCCESS;
        }
        try {
            CreateVmResult res = cloudVmService.provision(request);
            if (res == null || res.getOperationId() == null) {
                logger.error(marker, "task {} 适配器未返回有效 operationId", taskId);
                return TaskFlowStatusEnum.ABORT;
            }
            this.operationId = res.getOperationId();
            this.vmIds = res.getVmIds() != null ? new ArrayList<Long>(res.getVmIds()) : new ArrayList<Long>();
            paramMap.put(TaskConstants.CLOUD_VM_OPERATION_ID_KEY, this.operationId);
            paramMap.put(TaskConstants.CLOUD_VM_IDS_KEY, this.vmIds);
            logger.info(marker, "task {} 已提交云主机创建: operationId={}, vmIds={}", taskId, operationId, vmIds);
            return TaskFlowStatusEnum.SUCCESS;
        } catch (Exception ex) {
            logger.error(marker, "task {} 提交云主机创建失败: {}", taskId, ex.getMessage(), ex);
            return TaskFlowStatusEnum.ABORT;
        }
    }

    public TaskFlowStatusEnum waitOperation() {
        if (operationId == null) {
            logger.error(marker, "task {} operationId 为空，无法轮询创建状态", taskId);
            return TaskFlowStatusEnum.ABORT;
        }
        long deadlineMs = System.currentTimeMillis() + TaskConstants.CLOUD_VM_PROVISION_TIMEOUT * 1000L;
        while (System.currentTimeMillis() < deadlineMs) {
            long startMs = System.currentTimeMillis();
            CloudOperationVO op;
            try {
                op = cloudVmService.getOperation(operationId, 30);
            } catch (Exception ex) {
                logger.error(marker, "task {} 查询操作 operationId={} 失败: {}", taskId, operationId, ex.getMessage(), ex);
                return TaskFlowStatusEnum.ABORT;
            }
            if (op == null) {
                logger.error(marker, "task {} 操作记录不存在: operationId={}", taskId, operationId);
                return TaskFlowStatusEnum.ABORT;
            }
            if (op.getVmIds() != null && !op.getVmIds().isEmpty() && vmIds.isEmpty()) {
                this.vmIds = new ArrayList<Long>(op.getVmIds());
                paramMap.put(TaskConstants.CLOUD_VM_IDS_KEY, this.vmIds);
            }
            if ("SUCCESS".equals(op.getStatus())) {
                logger.info(marker, "task {} 云主机创建操作完成: operationId={}, vmIds={}", taskId, operationId, vmIds);
                return TaskFlowStatusEnum.SUCCESS;
            }
            if ("FAILED".equals(op.getStatus())) {
                logger.error(marker, "task {} 云主机创建失败: operationId={}, errorCode={}, message={}",
                        taskId, operationId, op.getErrorCode(), op.getErrorMessage());
                return TaskFlowStatusEnum.ABORT;
            }
            // M3 短轮询场景下避免空转；M4 长轮询服务端挂起 30s 后几乎无需额外等待
            if (pollSleepSeconds > 0 && (System.currentTimeMillis() - startMs) < pollSleepSeconds * 1000L) {
                sleepSeconds(pollSleepSeconds);
            }
        }
        logger.error(marker, "task {} 等待云主机创建超时({}s): operationId={}",
                taskId, TaskConstants.CLOUD_VM_PROVISION_TIMEOUT, operationId);
        return TaskFlowStatusEnum.ABORT;
    }

    public TaskFlowStatusEnum checkSsh() {
        if (vmIds == null || vmIds.isEmpty()) {
            logger.error(marker, "task {} vmIds 为空，无法进行 SSH 连通性检查", taskId);
            return TaskFlowStatusEnum.ABORT;
        }
        for (Long vmId : vmIds) {
            CloudVmVO vm = cloudVmService.getVm(vmId, true);
            if (vm == null || !"RUNNING".equals(vm.getStatus()) || StringUtils.isBlank(vm.getPrivateIp())) {
                logger.error(marker, "task {} 云主机尚未 RUNNING 或无内网 IP: vmId={}, status={}",
                        taskId, vmId, vm == null ? null : vm.getStatus());
                return TaskFlowStatusEnum.ABORT;
            }
            String ip = vm.getPrivateIp();
            boolean connected = false;
            for (int attempt = 1; attempt <= sshMaxAttempts; attempt++) {
                if (checkMachineIsConnect(ip)) {
                    connected = true;
                    break;
                }
                logger.warn(marker, "task {} SSH 登录重试 {}/{} 失败: vmId={}, ip={}",
                        taskId, attempt, sshMaxAttempts, vmId, ip);
                if (attempt < sshMaxAttempts && sshRetrySleepSeconds > 0) {
                    sleepSeconds(sshRetrySleepSeconds);
                }
            }
            if (!connected) {
                logger.error(marker, "task {} SSH 登录失败: ip={}, 请检查 cachecloud.machine.ssh 配置与 adaptor bootstrap 配置是否一致（集成设计 §3.3）",
                        taskId, ip);
                return TaskFlowStatusEnum.ABORT;
            }
            logger.info(marker, "task {} SSH 登录校验通过: vmId={}, ip={}", taskId, vmId, ip);
        }
        return TaskFlowStatusEnum.SUCCESS;
    }

    public TaskFlowStatusEnum registerMachine() {
        if (vmIds == null || vmIds.isEmpty()) {
            logger.error(marker, "task {} vmIds 为空，无法注册主机池", taskId);
            return TaskFlowStatusEnum.ABORT;
        }
        Integer useType = request.getUseType();
        for (Long vmId : vmIds) {
            CloudVmVO vm = cloudVmService.getVm(vmId, true);
            if (vm == null || StringUtils.isBlank(vm.getPrivateIp())) {
                logger.error(marker, "task {} 无法读取云主机信息: vmId={}", taskId, vmId);
                return TaskFlowStatusEnum.ABORT;
            }
            if (registeredIps.contains(vm.getPrivateIp())) {
                logger.info(marker, "task {} 主机已在先前步骤注册，跳过: vmId={}, ip={}", taskId, vmId, vm.getPrivateIp());
                continue;
            }
            try {
                cloudVmService.registerToHostPool(vmId, useType);
                registeredIps.add(vm.getPrivateIp());
                paramMap.put(TaskConstants.CLOUD_VM_REGISTERED_IPS_KEY, new ArrayList<String>(registeredIps));
                persistParams();
                logger.info(marker, "task {} 已将云主机注册入主机池: vmId={}, ip={}", taskId, vmId, vm.getPrivateIp());
            } catch (Exception ex) {
                logger.error(marker, "task {} 注册云主机到主机池失败: vmId={}, ip={}, reason={}",
                        taskId, vmId, vm.getPrivateIp(), ex.getMessage(), ex);
                return TaskFlowStatusEnum.ABORT;
            }
        }
        return TaskFlowStatusEnum.SUCCESS;
    }

    public TaskFlowStatusEnum showResult() {
        if (vmIds != null) {
            for (Long vmId : vmIds) {
                try {
                    CloudVmVO vm = cloudVmService.getVm(vmId, false);
                    if (vm != null) {
                        logger.info(marker, "task {} 开通完成: vmId={}, ip={}, zone={}, 规格={}C/{}G/{}G",
                                taskId, vmId, vm.getPrivateIp(), vm.getZoneId(),
                                vm.getCpu(), vm.getMemoryGb(), vm.getDiskGb());
                    }
                } catch (Exception ex) {
                    logger.warn(marker, "task {} 输出结果摘要时读取云主机信息失败(不影响已入池状态): vmId={}, reason={}",
                            taskId, vmId, ex.getMessage());
                }
            }
        }
        logger.info(marker, "task {} 全部云主机已就绪并加入 CacheCloud 主机池（Redis 二进制将在首次部署应用时自动拉取安装）", taskId);
        return TaskFlowStatusEnum.SUCCESS;
    }

    private void persistParams() {
        if (taskService != null) {
            try {
                taskService.updateParam(taskId, JSON.toJSONString(paramMap));
            } catch (Exception ex) {
                logger.warn(marker, "task {} 持久化中间断点参数失败: {}", taskId, ex.getMessage());
            }
        }
    }

    static Long toLong(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Number) {
            return ((Number) val).longValue();
        }
        String s = String.valueOf(val).trim();
        return s.isEmpty() ? null : Long.valueOf(s);
    }

    static List<Long> toLongList(Object val) {
        List<Long> out = new ArrayList<Long>();
        if (val instanceof Collection) {
            for (Object item : (Collection<?>) val) {
                Long n = toLong(item);
                if (n != null) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    static Set<String> toStringSet(Object val) {
        Set<String> out = new LinkedHashSet<String>();
        if (val instanceof Collection) {
            for (Object item : (Collection<?>) val) {
                if (item != null) {
                    String s = String.valueOf(item).trim();
                    if (!s.isEmpty()) {
                        out.add(s);
                    }
                }
            }
        }
        return out;
    }
}
