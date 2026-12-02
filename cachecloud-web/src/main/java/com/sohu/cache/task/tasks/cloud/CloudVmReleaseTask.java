package com.sohu.cache.task.tasks.cloud;

import com.alibaba.fastjson.JSON;
import com.sohu.cache.entity.InstanceInfo;
import com.sohu.cache.entity.MachineInfo;
import com.sohu.cache.task.BaseTask;
import com.sohu.cache.task.constant.TaskConstants;
import com.sohu.cache.task.constant.TaskStepFlowEnum.TaskFlowStatusEnum;
import com.sohu.cache.web.service.CloudVmService;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import org.apache.commons.collections.MapUtils;
import org.apache.commons.lang.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.springframework.beans.factory.config.ConfigurableBeanFactory.SCOPE_PROTOTYPE;

/**
 * 云主机安全下线并销毁的异步任务（6 步可断点续跑，integration §4.5）
 */
@Component("CloudVmReleaseTask")
@Scope(SCOPE_PROTOTYPE)
public class CloudVmReleaseTask extends BaseTask {

    @Autowired
    private CloudVmService cloudVmService;

    private List<Long> vmIds;
    private boolean force;
    private Set<Long> unregisteredIds;
    private Set<Long> deletedVmIds;
    private List<Long> operationIds;

    private int pollSleepSeconds = 2;

    void setPollSleepSeconds(int pollSleepSeconds) {
        this.pollSleepSeconds = Math.max(0, pollSleepSeconds);
    }

    @Override
    public List<String> getTaskSteps() {
        return Arrays.asList(
                TaskConstants.INIT_METHOD_KEY,
                "checkNoInstances",
                "unregisterMachine",
                "deleteVm",
                "waitOperation",
                "showResult"
        );
    }

    @Override
    public TaskFlowStatusEnum init() {
        super.init();
        this.vmIds = CloudVmProvisionTask.toLongList(paramMap.get(TaskConstants.CLOUD_VM_IDS_KEY));
        if (this.vmIds.isEmpty()) {
            logger.error(marker, "task {} 释放云主机任务缺少 vmIds 参数", taskId);
            return TaskFlowStatusEnum.ABORT;
        }
        this.force = MapUtils.getBooleanValue(paramMap, TaskConstants.CLOUD_VM_FORCE_KEY, false);
        this.unregisteredIds = new LinkedHashSet<Long>(
                CloudVmProvisionTask.toLongList(paramMap.get(TaskConstants.CLOUD_VM_UNREGISTERED_IDS_KEY)));
        this.deletedVmIds = new LinkedHashSet<Long>(
                CloudVmProvisionTask.toLongList(paramMap.get(TaskConstants.CLOUD_VM_DELETED_IDS_KEY)));
        this.operationIds = CloudVmProvisionTask.toLongList(paramMap.get(TaskConstants.CLOUD_VM_OPERATION_IDS_KEY));
        logger.info(marker, "task {} init 完成: vmIds={}, force={}, unregistered={}, deletedVmIds={}, operationIds={}",
                taskId, vmIds, force, unregisteredIds, deletedVmIds, operationIds);
        return TaskFlowStatusEnum.SUCCESS;
    }

    public TaskFlowStatusEnum checkNoInstances() {
        for (Long vmId : vmIds) {
            CloudVmVO vm = cloudVmService.getVm(vmId, false);
            if (vm == null || StringUtils.isBlank(vm.getPrivateIp())) {
                continue;
            }
            MachineInfo info = machineCenter.getMachineInfoByIp(vm.getPrivateIp());
            if (info == null) {
                continue;
            }
            List<InstanceInfo> instances = machineCenter.getMachineInstanceInfo(vm.getPrivateIp());
            if (instances != null && !instances.isEmpty()) {
                logger.error(marker, "task {} 机器 {} (vmId={}) 下仍有 {} 个 Redis 实例，禁止释放，请先下线实例",
                        taskId, vm.getPrivateIp(), vmId, instances.size());
                return TaskFlowStatusEnum.ABORT;
            }
        }
        logger.info(marker, "task {} 实例检查通过，目标云主机均无残留运行实例", taskId);
        return TaskFlowStatusEnum.SUCCESS;
    }

    public TaskFlowStatusEnum unregisterMachine() {
        for (Long vmId : vmIds) {
            if (unregisteredIds.contains(vmId)) {
                logger.info(marker, "task {} vmId={} 已在先前步骤从主机池注销，跳过", taskId, vmId);
                continue;
            }
            try {
                cloudVmService.unregisterFromHostPool(vmId);
                unregisteredIds.add(vmId);
                paramMap.put(TaskConstants.CLOUD_VM_UNREGISTERED_IDS_KEY, new ArrayList<Long>(unregisteredIds));
                persistParams();
                logger.info(marker, "task {} 已将 vmId={} 从主机池注销并回写 REMOVED", taskId, vmId);
            } catch (Exception ex) {
                logger.error(marker, "task {} 注销主机池失败: vmId={}, reason={}", taskId, vmId, ex.getMessage(), ex);
                return TaskFlowStatusEnum.ABORT;
            }
        }
        return TaskFlowStatusEnum.SUCCESS;
    }

    public TaskFlowStatusEnum deleteVm() {
        for (Long vmId : vmIds) {
            if (deletedVmIds.contains(vmId)) {
                logger.info(marker, "task {} vmId={} 已在先前步骤提交销毁或跳过，断点续跑跳过", taskId, vmId);
                continue;
            }
            CloudVmVO vm = cloudVmService.getVm(vmId, false);
            if (vm == null || "TERMINATED".equals(vm.getStatus())) {
                logger.info(marker, "task {} vmId={} 已处于 TERMINATED 或不存在，跳过销毁", taskId, vmId);
                deletedVmIds.add(vmId);
                paramMap.put(TaskConstants.CLOUD_VM_DELETED_IDS_KEY, new ArrayList<Long>(deletedVmIds));
                persistParams();
                continue;
            }
            if (vm.getManaged() != null && vm.getManaged() == 0) {
                logger.info(marker, "task {} vmId={} 为仅纳管非托管主机(managed=0)，仅完成主机池注销，不执行云端销毁",
                        taskId, vmId);
                deletedVmIds.add(vmId);
                paramMap.put(TaskConstants.CLOUD_VM_DELETED_IDS_KEY, new ArrayList<Long>(deletedVmIds));
                persistParams();
                continue;
            }
            try {
                CloudOperationVO op = cloudVmService.deleteVm(vmId, force);
                if (op != null && op.getId() != null) {
                    operationIds.add(op.getId());
                }
                deletedVmIds.add(vmId);
                paramMap.put(TaskConstants.CLOUD_VM_OPERATION_IDS_KEY, new ArrayList<Long>(operationIds));
                paramMap.put(TaskConstants.CLOUD_VM_DELETED_IDS_KEY, new ArrayList<Long>(deletedVmIds));
                persistParams();
            } catch (Exception ex) {
                logger.error(marker, "task {} 提交销毁云主机失败: vmId={}, reason={}", taskId, vmId, ex.getMessage(), ex);
                return TaskFlowStatusEnum.ABORT;
            }
        }
        paramMap.put(TaskConstants.CLOUD_VM_OPERATION_IDS_KEY, new ArrayList<Long>(operationIds));
        paramMap.put(TaskConstants.CLOUD_VM_DELETED_IDS_KEY, new ArrayList<Long>(deletedVmIds));
        logger.info(marker, "task {} 已提交全部销毁操作: operationIds={}", taskId, operationIds);
        return TaskFlowStatusEnum.SUCCESS;
    }

    public TaskFlowStatusEnum waitOperation() {
        if (operationIds.isEmpty()) {
            logger.info(marker, "task {} 无待等待的云端销毁操作", taskId);
            return TaskFlowStatusEnum.SUCCESS;
        }
        long deadlineMs = System.currentTimeMillis() + TaskConstants.CLOUD_VM_RELEASE_TIMEOUT * 1000L;
        while (System.currentTimeMillis() < deadlineMs) {
            long startMs = System.currentTimeMillis();
            List<CloudOperationVO> ops;
            try {
                ops = cloudVmService.waitOperations(operationIds, 30, "all");
            } catch (Exception ex) {
                logger.error(marker, "task {} 查询销毁操作失败: operationIds={}, reason={}",
                        taskId, operationIds, ex.getMessage(), ex);
                return TaskFlowStatusEnum.ABORT;
            }
            boolean allSuccess = ops != null && ops.size() == operationIds.size();
            if (ops != null) {
                for (CloudOperationVO op : ops) {
                    if ("FAILED".equals(op.getStatus())) {
                        logger.error(marker, "task {} 销毁云主机失败: opId={}, errorCode={}, message={}",
                                taskId, op.getId(), op.getErrorCode(), op.getErrorMessage());
                        return TaskFlowStatusEnum.ABORT;
                    }
                    if (!"SUCCESS".equals(op.getStatus())) {
                        allSuccess = false;
                    }
                }
            }
            if (allSuccess) {
                logger.info(marker, "task {} 全部云主机销毁操作已完成: operationIds={}", taskId, operationIds);
                return TaskFlowStatusEnum.SUCCESS;
            }
            if (pollSleepSeconds > 0 && (System.currentTimeMillis() - startMs) < pollSleepSeconds * 1000L) {
                sleepSeconds(pollSleepSeconds);
            }
        }
        logger.error(marker, "task {} 等待云主机销毁超时({}s): operationIds={}",
                taskId, TaskConstants.CLOUD_VM_RELEASE_TIMEOUT, operationIds);
        return TaskFlowStatusEnum.ABORT;
    }

    public TaskFlowStatusEnum showResult() {
        logger.info(marker, "task {} 云主机释放完成: vmIds={}, operationIds={}", taskId, vmIds, operationIds);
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
}
