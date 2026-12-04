package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.network.NetworkResourceStatus;
import com.sohu.cache.cloud.network.dao.CloudSubnetDao;
import com.sohu.cache.cloud.network.dao.CloudVpcDao;
import com.sohu.cache.cloud.network.entity.CloudSubnet;
import com.sohu.cache.cloud.network.entity.CloudVpc;
import com.sohu.cache.cloud.operation.dao.CloudOperationDao;
import com.sohu.cache.cloud.operation.entity.CloudOperation;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.CredentialAuthType;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.vm.SshProbe;
import com.sohu.cache.cloud.vm.dao.CloudVmDao;
import com.sohu.cache.cloud.vm.entity.CloudVm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 异步操作定时轮询器：按 (credentialId, regionId) 分组批量查询云厂商状态，驱动操作终态与 SSH 探活
 */
@Component
public class OperationPoller {

    private static final Logger log = LoggerFactory.getLogger(OperationPoller.class);
    private static final int BATCH_LIMIT = 50;
    private static final int REAP_LIMIT = 200;
    private static final int SSH_PORT = 22;
    private static final int SSH_CONNECT_TIMEOUT_MS = 3000;

    private final CloudOperationDao operationDao;
    private final OperationService operationService;
    private final CloudVmDao vmDao;
    private final CloudVpcDao vpcDao;
    private final CloudSubnetDao subnetDao;
    private final CredentialService credentialService;
    private final CloudProviderRegistry providerRegistry;
    private final SshProbe sshProbe;
    private final CpaProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<Long, Instant> sshProbeStartedAt = new ConcurrentHashMap<Long, Instant>();

    @Autowired
    public OperationPoller(CloudOperationDao operationDao,
                           OperationService operationService,
                           CloudVmDao vmDao,
                           CloudVpcDao vpcDao,
                           CloudSubnetDao subnetDao,
                           CredentialService credentialService,
                           CloudProviderRegistry providerRegistry,
                           SshProbe sshProbe,
                           CpaProperties properties) {
        this(operationDao, operationService, vmDao, vpcDao, subnetDao,
                credentialService, providerRegistry, sshProbe, properties, Clock.systemUTC());
    }

    public OperationPoller(CloudOperationDao operationDao,
                           OperationService operationService,
                           CloudVmDao vmDao,
                           CredentialService credentialService,
                           CloudProviderRegistry providerRegistry,
                           SshProbe sshProbe,
                           CpaProperties properties,
                           Clock clock) {
        this(operationDao, operationService, vmDao, null, null,
                credentialService, providerRegistry, sshProbe, properties, clock);
    }

    public OperationPoller(CloudOperationDao operationDao,
                           OperationService operationService,
                           CloudVmDao vmDao,
                           CloudVpcDao vpcDao,
                           CloudSubnetDao subnetDao,
                           CredentialService credentialService,
                           CloudProviderRegistry providerRegistry,
                           SshProbe sshProbe,
                           CpaProperties properties,
                           Clock clock) {
        this.operationDao = operationDao;
        this.operationService = operationService;
        this.vmDao = vmDao;
        this.vpcDao = vpcDao;
        this.subnetDao = subnetDao;
        this.credentialService = credentialService;
        this.providerRegistry = providerRegistry;
        this.sshProbe = sshProbe;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${cpa.operation.poll-interval-ms:10000}")
    public void poll() {
        try {
            pollOnce();
        } catch (Exception ex) {
            log.error("异步操作轮询异常", ex);
        }
    }

    public void pollOnce() {
        Instant now = clock.instant();
        // 1. 回收滞留的 PENDING 操作（提交后进程中断等异常导致永远 PENDING，会永久占用资源互斥）
        reapStalePendingOperations(now);
        // 2. 兜底判超时：未进入本轮批次的 RUNNING 操作也要按 create_time 判超时
        Set<Long> timedOutIds = failTimedOutRunningOperations(now);

        List<CloudOperation> runningOps = operationDao.selectRunning(BATCH_LIMIT);
        if (runningOps != null && !timedOutIds.isEmpty()) {
            runningOps = excludeIds(runningOps, timedOutIds);
        }
        if (runningOps == null || runningOps.isEmpty()) {
            sshProbeStartedAt.clear();
            return;
        }
        if (runningOps.size() < BATCH_LIMIT) {
            Set<Long> activeIds = new LinkedHashSet<Long>(runningOps.size());
            for (CloudOperation op : runningOps) {
                if (op.getId() != null) {
                    activeIds.add(op.getId());
                }
            }
            sshProbeStartedAt.keySet().retainAll(activeIds);
        }

        Map<GroupKey, List<CloudOperation>> vmGroups = new LinkedHashMap<GroupKey, List<CloudOperation>>();
        Map<GroupKey, List<CloudOperation>> vpcGroups = new LinkedHashMap<GroupKey, List<CloudOperation>>();
        Map<GroupKey, List<CloudOperation>> subnetGroups = new LinkedHashMap<GroupKey, List<CloudOperation>>();
        for (CloudOperation op : runningOps) {
            GroupKey key = new GroupKey(op.getCredentialId(), op.getRegionId(), op.getProviderCode());
            if ("VM".equals(op.getResourceType())) {
                addToGroup(vmGroups, key, op);
            } else if ("VPC".equals(op.getResourceType())) {
                addToGroup(vpcGroups, key, op);
            } else if ("SUBNET".equals(op.getResourceType())) {
                addToGroup(subnetGroups, key, op);
            } else {
                log.debug("忽略未知资源类型操作轮询: opId={}, resourceType={}", op.getId(), op.getResourceType());
            }
        }

        for (Map.Entry<GroupKey, List<CloudOperation>> entry : vmGroups.entrySet()) {
            try {
                pollVmGroup(entry.getKey(), entry.getValue(), now);
            } catch (Exception ex) {
                log.error("VM 分组轮询异常，跳过本组并继续其他分组: credentialId={}, provider={}, region={}",
                        entry.getKey().credentialId, entry.getKey().providerCode, entry.getKey().regionId, ex);
            }
        }
        for (Map.Entry<GroupKey, List<CloudOperation>> entry : vpcGroups.entrySet()) {
            try {
                pollVpcGroup(entry.getKey(), entry.getValue(), now);
            } catch (Exception ex) {
                log.error("VPC 分组轮询异常，跳过本组并继续其他分组: credentialId={}, provider={}, region={}",
                        entry.getKey().credentialId, entry.getKey().providerCode, entry.getKey().regionId, ex);
            }
        }
        for (Map.Entry<GroupKey, List<CloudOperation>> entry : subnetGroups.entrySet()) {
            try {
                pollSubnetGroup(entry.getKey(), entry.getValue(), now);
            } catch (Exception ex) {
                log.error("子网分组轮询异常，跳过本组并继续其他分组: credentialId={}, provider={}, region={}",
                        entry.getKey().credentialId, entry.getKey().providerCode, entry.getKey().regionId, ex);
            }
        }
    }

    private static void addToGroup(Map<GroupKey, List<CloudOperation>> map, GroupKey key, CloudOperation op) {
        List<CloudOperation> group = map.get(key);
        if (group == null) {
            group = new ArrayList<CloudOperation>();
            map.put(key, group);
        }
        group.add(op);
    }

    /**
     * 回收滞留的 PENDING 操作：submit() 先以 PENDING 落库、调用厂商后才转 RUNNING，
     * 若进程在两者之间被中断（重启/OOM/kill），该行会永远停留在 PENDING：
     * 轮询器捞不到它（只捞 RUNNING）而互斥检查却会计数（PENDING+RUNNING），
     * 导致该 resource_id 上的后续操作永久 409。此处按 create_time 超时判定并置为 FAILED(TIMEOUT)，
     * 由 OperationService.markFailed 唤醒等待中的长轮询。
     */
    private void reapStalePendingOperations(Instant now) {
        List<CloudOperation> stale = operationDao.selectStalePending(timeoutMinutes(), REAP_LIMIT);
        if (stale == null || stale.isEmpty()) {
            return;
        }
        for (CloudOperation op : stale) {
            if (op == null || op.getId() == null) {
                continue;
            }
            if (!OperationService.STATUS_PENDING.equalsIgnoreCase(op.getStatus())) {
                continue;
            }
            if (!isCreateTimeTimedOut(op, now)) {
                continue;
            }
            operationService.markFailed(op.getId(), OperationErrorCode.TIMEOUT,
                    "操作提交后长时间未进入执行状态，已回收为超时", null);
            log.warn("回收滞留的 PENDING 操作: opId={}, action={}, provider={}",
                    op.getId(), op.getAction(), op.getProviderCode());
        }
    }

    /**
     * 兜底判超时：整体超时只依赖 create_time，不需要轮询厂商，因此本轮未进入批次的
     * RUNNING 操作同样必须被判超时，否则批次之外的运行中操作会永远 RUNNING 并持续占用资源互斥
     */
    private Set<Long> failTimedOutRunningOperations(Instant now) {
        Set<Long> timedOutIds = new LinkedHashSet<Long>();
        List<CloudOperation> timedOut = operationDao.selectTimedOutRunning(timeoutMinutes(), REAP_LIMIT);
        if (timedOut == null || timedOut.isEmpty()) {
            return timedOutIds;
        }
        for (CloudOperation op : timedOut) {
            if (op == null || op.getId() == null) {
                continue;
            }
            if (!OperationService.STATUS_RUNNING.equalsIgnoreCase(op.getStatus())) {
                continue;
            }
            if (!isCreateTimeTimedOut(op, now)) {
                continue;
            }
            timedOutIds.add(op.getId());
            failOperationByResourceType(op, OperationErrorCode.TIMEOUT, "异步操作超时（未在本轮轮询窗口内推进）");
        }
        return timedOutIds;
    }

    private static List<CloudOperation> excludeIds(List<CloudOperation> ops, Set<Long> excluded) {
        List<CloudOperation> result = new ArrayList<CloudOperation>(ops.size());
        for (CloudOperation op : ops) {
            if (op == null || op.getId() == null || !excluded.contains(op.getId())) {
                result.add(op);
            }
        }
        return result;
    }

    /**
     * 按资源类型选择失败处理方式：虚机需要清理 target_status 与 SSH 探测状态，网络资源需要标记创建行失败
     */
    private void failOperationByResourceType(CloudOperation op, String errorCode, String message) {
        if ("VM".equals(op.getResourceType())) {
            failOperation(op, loadTargetVms(op), errorCode, message);
            return;
        }
        failNetworkOperation(op, errorCode, message);
    }

    /**
     * 网络类操作失败：把对应资源行标记为 Failed。
     * 创建与删除都要处理：删除失败时资源行会停留在 Deleting（同步不再覆盖在途状态），
     * 永远无法恢复成 Available，必须落到 Failed 才能被同步纠正或如实上报。
     */
    private void failNetworkOperation(CloudOperation op, String errorCode, String message) {
        markResourceRowFailed(op);
        operationService.markFailed(op.getId(), errorCode, message, null);
    }

    private void markResourceRowFailed(CloudOperation op) {
        if (op.getResourceId() == null) {
            return;
        }
        if (OperationAction.CREATE_VPC.name().equals(op.getAction())
                || OperationAction.DELETE_VPC.name().equals(op.getAction())) {
            if (vpcDao == null) {
                return;
            }
            CloudVpc row = vpcDao.selectByCloudId(op.getProviderCode(), op.getRegionId(), op.getResourceId());
            if (row != null) {
                vpcDao.updateStatus(row.getId(), NetworkResourceStatus.FAILED);
            }
        } else if (OperationAction.CREATE_SUBNET.name().equals(op.getAction())
                || OperationAction.DELETE_SUBNET.name().equals(op.getAction())) {
            if (subnetDao == null) {
                return;
            }
            CloudSubnet row = subnetDao.selectByCloudId(op.getProviderCode(), op.getRegionId(), op.getResourceId());
            if (row != null) {
                subnetDao.updateStatus(row.getId(), NetworkResourceStatus.FAILED);
            }
        }
    }

    /**
     * 限流跳过的分组必须刷新 update_time，否则它会一直排在批次头部被反复选中，
     * 导致批次之外的操作永远得不到轮询与超时判定
     */
    private void touchGroup(List<CloudOperation> ops) {
        for (CloudOperation op : ops) {
            if (op != null && op.getId() != null) {
                operationService.touch(op.getId());
            }
        }
    }

    private long timeoutSeconds() {
        return timeoutMinutes() * 60L;
    }

    private int timeoutMinutes() {
        return Math.max(1, properties.getOperation().getTimeoutMinutes());
    }

    /**
     * 整体超时判定：优先用数据库自己算出的存活秒数（{@code elapsed_seconds}），
     * 只有在没有该字段时（例如单元测试里手工构造的对象）才回退到时间戳比较。
     *
     * <p>不能用回读的 create_time 直接和 now 比较：JDBC 的 serverTimezone 与 MySQL 服务器时区
     * 不一致时（例如本地开发栈 MySQL 跑 UTC、应用按 Asia/Shanghai 解析）回读时间戳会整体平移，
     * 会把刚创建的操作误判成「已超时」。</p>
     */
    private boolean isCreateTimeTimedOut(CloudOperation op, Instant now) {
        if (op == null) {
            return false;
        }
        Long elapsedSeconds = op.getElapsedSeconds();
        if (elapsedSeconds != null) {
            return elapsedSeconds >= timeoutSeconds();
        }
        if (op.getCreateTime() == null) {
            return false;
        }
        long elapsed = Duration.between(op.getCreateTime().toInstant(), now).getSeconds();
        return elapsed >= timeoutSeconds();
    }

    private void pollVpcGroup(GroupKey groupKey, List<CloudOperation> ops, Instant now) {
        CloudCredential credential;
        CloudProvider provider;
        try {
            credential = credentialService.loadDto(groupKey.credentialId);
            provider = providerRegistry.get(groupKey.providerCode);
        } catch (CpaException ex) {
            failNetworkGroup(ops, ex.getCode().name(), ex.getMessage());
            return;
        }
        if (isStsExpired(credential, now)) {
            failNetworkGroup(ops, ErrorCode.CREDENTIAL_EXPIRED.name(), "STS 临时凭证已过期，无法继续轮询操作状态");
            return;
        }
        Map<String, Vpc> liveMap = new HashMap<String, Vpc>();
        try {
            List<Vpc> vpcs = provider.listVpcs(credential, groupKey.regionId, null);
            if (vpcs != null) {
                for (Vpc v : vpcs) {
                    if (v != null && v.getVpcId() != null) {
                        liveMap.put(v.getVpcId(), v);
                    }
                }
            }
        } catch (ProviderException ex) {
            if (ex.isThrottling()) {
                log.warn("云厂商限流，跳过本轮 VPC 轮询: provider={}, region={}", groupKey.providerCode, groupKey.regionId);
                touchGroup(ops);
                return;
            }
            handleNetworkPollError(ops, ex, now);
            return;
        }
        for (CloudOperation op : ops) {
            Vpc live = op.getResourceId() == null ? null : liveMap.get(op.getResourceId());
            if (OperationAction.CREATE_VPC.name().equals(op.getAction())) {
                if (live != null && isAvailableStatus(live.getStatus())) {
                    if (vpcDao != null && op.getResourceId() != null) {
                        CloudVpc row = vpcDao.selectByCloudId(op.getProviderCode(), op.getRegionId(), op.getResourceId());
                        if (row != null) {
                            vpcDao.updateStatus(row.getId(), live.getStatus() == null ? "Available" : live.getStatus());
                        }
                    }
                    operationService.markSuccess(op.getId(), null);
                    continue;
                }
            } else if (OperationAction.DELETE_VPC.name().equals(op.getAction())) {
                if (live == null) {
                    // 删除完成前必须复查：删除窗口内被放行的 CREATE_SUBNET 会让子网行指向一个即将消失的 VPC，
                    // 直接删掉 VPC 行会让子网行成为孤儿（schema 无外键），子网操作只能等到 30 分钟超时
                    long subnetCount = countSubnetsOfVpc(op);
                    if (subnetCount > 0) {
                        failNetworkOperation(op, ErrorCode.CONFLICT.name(),
                                "VPC 下仍有 " + subnetCount + " 个子网，删除操作失败，已保留 VPC 记录以避免子网成为孤儿");
                        continue;
                    }
                    if (vpcDao != null && op.getResourceId() != null) {
                        CloudVpc row = vpcDao.selectByCloudId(op.getProviderCode(), op.getRegionId(), op.getResourceId());
                        if (row != null) {
                            vpcDao.deleteById(row.getId());
                        }
                    }
                    operationService.markSuccess(op.getId(), null);
                    continue;
                }
            }
            if (isOverallTimedOut(op, now)) {
                failNetworkOperation(op, OperationErrorCode.TIMEOUT, "VPC 异步操作超时");
            } else {
                operationService.touch(op.getId());
            }
        }
    }

    private void pollSubnetGroup(GroupKey groupKey, List<CloudOperation> ops, Instant now) {
        CloudCredential credential;
        CloudProvider provider;
        try {
            credential = credentialService.loadDto(groupKey.credentialId);
            provider = providerRegistry.get(groupKey.providerCode);
        } catch (CpaException ex) {
            failNetworkGroup(ops, ex.getCode().name(), ex.getMessage());
            return;
        }
        if (isStsExpired(credential, now)) {
            failNetworkGroup(ops, ErrorCode.CREDENTIAL_EXPIRED.name(), "STS 临时凭证已过期，无法继续轮询操作状态");
            return;
        }
        Map<String, Subnet> liveMap = new HashMap<String, Subnet>();
        try {
            List<Subnet> subnets = provider.listSubnets(credential, groupKey.regionId, null, null);
            if (subnets != null) {
                for (Subnet s : subnets) {
                    if (s != null && s.getSubnetId() != null) {
                        liveMap.put(s.getSubnetId(), s);
                    }
                }
            }
        } catch (ProviderException ex) {
            if (ex.isThrottling()) {
                log.warn("云厂商限流，跳过本轮子网轮询: provider={}, region={}", groupKey.providerCode, groupKey.regionId);
                touchGroup(ops);
                return;
            }
            handleNetworkPollError(ops, ex, now);
            return;
        }
        for (CloudOperation op : ops) {
            Subnet live = op.getResourceId() == null ? null : liveMap.get(op.getResourceId());
            if (OperationAction.CREATE_SUBNET.name().equals(op.getAction())) {
                if (live != null) {
                    if (subnetDao != null && op.getResourceId() != null) {
                        CloudSubnet row = subnetDao.selectByCloudId(op.getProviderCode(), op.getRegionId(), op.getResourceId());
                        if (row != null) {
                            subnetDao.updateStatus(row.getId(), "Available");
                        }
                    }
                    operationService.markSuccess(op.getId(), null);
                    continue;
                }
            } else if (OperationAction.DELETE_SUBNET.name().equals(op.getAction())) {
                if (live == null) {
                    // 同理：仍有云主机挂在该子网上时不得删掉子网行，否则虚机行的 subnet_id 会指向已消失的子网
                    long vmCount = countVmsOfSubnet(op);
                    if (vmCount > 0) {
                        failNetworkOperation(op, ErrorCode.CONFLICT.name(),
                                "子网下仍有 " + vmCount + " 台活跃云主机，删除操作失败，已保留子网记录");
                        continue;
                    }
                    if (subnetDao != null && op.getResourceId() != null) {
                        CloudSubnet row = subnetDao.selectByCloudId(op.getProviderCode(), op.getRegionId(), op.getResourceId());
                        if (row != null) {
                            subnetDao.deleteById(row.getId());
                        }
                    }
                    operationService.markSuccess(op.getId(), null);
                    continue;
                }
            }
            if (isOverallTimedOut(op, now)) {
                failNetworkOperation(op, OperationErrorCode.TIMEOUT, "子网异步操作超时");
            } else {
                operationService.touch(op.getId());
            }
        }
    }

    private void failNetworkGroup(List<CloudOperation> ops, String errorCode, String message) {
        for (CloudOperation op : ops) {
            failNetworkOperation(op, errorCode, message);
        }
    }

    private void handleNetworkPollError(List<CloudOperation> ops, ProviderException ex, Instant now) {
        for (CloudOperation op : ops) {
            if (isOverallTimedOut(op, now)) {
                failNetworkOperation(op, OperationErrorCode.TIMEOUT, "操作超时，最近错误: " + ex.getProviderMessage());
            } else {
                operationService.touch(op.getId());
            }
        }
    }

    /**
     * 统计仍引用该 VPC 的子网行（删除 VPC 完成前必须复查，避免子网行成为孤儿）
     */
    private long countSubnetsOfVpc(CloudOperation op) {
        if (subnetDao == null || op.getResourceId() == null) {
            return 0L;
        }
        long count = subnetDao.countByVpc(op.getProviderCode(), op.getRegionId(), op.getResourceId());
        return count < 0 ? 0L : count;
    }

    /**
     * 统计仍挂在该子网上的活跃云主机（删除子网完成前必须复查，避免虚机行指向已消失的子网）
     */
    private long countVmsOfSubnet(CloudOperation op) {
        if (vmDao == null || op.getResourceId() == null) {
            return 0L;
        }
        long count = vmDao.countActiveBySubnet(op.getProviderCode(), op.getRegionId(), op.getResourceId());
        return count < 0 ? 0L : count;
    }

    private static boolean isAvailableStatus(String status) {
        return status != null && "Available".equalsIgnoreCase(status);
    }

    private void pollVmGroup(GroupKey groupKey, List<CloudOperation> ops, Instant now) {
        CloudCredential credential;
        CloudProvider provider;
        try {
            credential = credentialService.loadDto(groupKey.credentialId);
            provider = providerRegistry.get(groupKey.providerCode);
        } catch (CpaException ex) {
            failGroup(ops, ex.getCode().name(), ex.getMessage());
            return;
        }
        if (isStsExpired(credential, now)) {
            failGroup(ops, ErrorCode.CREDENTIAL_EXPIRED.name(), "STS 临时凭证已过期，无法继续轮询操作状态");
            return;
        }
        Map<Long, List<CloudVm>> opVmsMap = new HashMap<Long, List<CloudVm>>();
        Set<String> allInstanceIds = new LinkedHashSet<String>();
        for (CloudOperation op : ops) {
            List<CloudVm> vms = loadTargetVms(op);
            opVmsMap.put(op.getId(), vms);
            for (CloudVm vm : vms) {
                if (vm.getInstanceId() != null && !vm.getInstanceId().isEmpty()) {
                    allInstanceIds.add(vm.getInstanceId());
                }
            }
            if (op.getResourceId() != null && !op.getResourceId().isEmpty()) {
                allInstanceIds.add(op.getResourceId());
            }
        }

        Map<String, VmInstance> providerMap = new HashMap<String, VmInstance>();
        if (!allInstanceIds.isEmpty()) {
            VmFilter filter = new VmFilter();
            filter.setInstanceIds(new ArrayList<String>(allInstanceIds));
            // 动作上下文：云厂商需要知道实例正处于哪种操作中才能消歧状态（删除中的实例会被报成 STOPPING）
            filter.setAction(resolveGroupAction(ops));
            try {
                List<VmInstance> instances = provider.listInstances(credential, groupKey.regionId, filter);
                if (instances != null) {
                    for (VmInstance inst : instances) {
                        if (inst != null && inst.getInstanceId() != null) {
                            providerMap.put(inst.getInstanceId(), inst);
                        }
                    }
                }
            } catch (ProviderException ex) {
                if (ex.isThrottling()) {
                    log.warn("云厂商限流，跳过本轮轮询: provider={}, region={}, message={}",
                            groupKey.providerCode, groupKey.regionId, ex.getProviderMessage());
                    touchGroup(ops);
                    return;
                }
                log.warn("云厂商查询实例状态失败，待下轮重试: provider={}, region={}, error={}",
                        groupKey.providerCode, groupKey.regionId, ex.getProviderMessage());
                for (CloudOperation op : ops) {
                    List<CloudVm> vms = opVmsMap.get(op.getId());
                    if (isOverallTimedOut(op, now)) {
                        failOperation(op, vms, OperationErrorCode.TIMEOUT, "操作超时，最近错误: " + ex.getProviderMessage());
                    } else {
                        operationService.touch(op.getId());
                    }
                }
                return;
            }
        }

        for (CloudOperation op : ops) {
            List<CloudVm> vms = opVmsMap.get(op.getId());
            evaluateVmOperation(op, vms, providerMap, now);
        }
    }

    /**
     * 解析本组 VM 操作的动作上下文：
     * 同组操作动作一致时直接使用该动作；动作不一致时以 DELETE_VM 优先 —— 删除中的实例被误报成 STOPPING
     * 会让虚机在实例消失后被判定为 UNKNOWN（而不是 TERMINATED），而「pending → STARTING」只是信息性差异。
     */
    private static OperationAction resolveGroupAction(List<CloudOperation> ops) {
        OperationAction action = null;
        boolean mixed = false;
        for (CloudOperation op : ops) {
            if (op == null || op.getAction() == null) {
                continue;
            }
            OperationAction current = parseAction(op.getAction());
            if (current == null) {
                continue;
            }
            if (action == null) {
                action = current;
            } else if (action != current) {
                mixed = true;
            }
        }
        if (action == null) {
            return null;
        }
        if (!mixed) {
            return action;
        }
        for (CloudOperation op : ops) {
            if (op != null && OperationAction.DELETE_VM.name().equals(op.getAction())) {
                return OperationAction.DELETE_VM;
            }
        }
        return action;
    }

    private static OperationAction parseAction(String action) {
        if (action == null) {
            return null;
        }
        try {
            return OperationAction.valueOf(action.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private void evaluateVmOperation(CloudOperation op,
                                     List<CloudVm> vms,
                                     Map<String, VmInstance> providerMap,
                                     Instant now) {
        String action = op.getAction();
        if (OperationAction.CREATE_VM.name().equals(action)) {
            evaluateCreateVm(op, vms, providerMap, now);
        } else if (OperationAction.DELETE_VM.name().equals(action)) {
            evaluateDeleteVm(op, vms, providerMap, now);
        } else if (OperationAction.START_VM.name().equals(action)
                || OperationAction.STOP_VM.name().equals(action)) {
            evaluatePowerVm(op, vms, providerMap, now);
        } else {
            operationService.touch(op.getId());
        }
    }

    private void evaluateCreateVm(CloudOperation op,
                                  List<CloudVm> vms,
                                  Map<String, VmInstance> providerMap,
                                  Instant now) {
        boolean allRunning = vms != null && !vms.isEmpty();
        List<String> privateIps = new ArrayList<String>();

        if (vms != null) {
            for (CloudVm vm : vms) {
                VmInstance inst = vm.getInstanceId() != null ? providerMap.get(vm.getInstanceId()) : null;
                if (inst == null) {
                    // 必须由本轮云厂商实时返回 RUNNING 状态，禁止回退到过期 DB 状态
                    allRunning = false;
                    continue;
                }
                syncVmFromProvider(vm, inst);
                if (inst.getStatus() != VmStatus.RUNNING) {
                    allRunning = false;
                    continue;
                }
                String liveIp = inst.getPrivateIp();
                if (liveIp != null && !liveIp.isEmpty()) {
                    privateIps.add(liveIp);
                } else if (properties.getOperation().isSshProbeEnabled()) {
                    allRunning = false;
                }
            }
        }

        if (allRunning) {
            if (!properties.getOperation().isSshProbeEnabled()) {
                completeSuccess(op, vms);
                return;
            }
            Instant probeStart = sshProbeStartedAt.computeIfAbsent(op.getId(), k -> now);
            boolean allSshOpen = privateIps.size() == vms.size();
            if (allSshOpen) {
                for (String ip : privateIps) {
                    if (!sshProbe.isOpen(op.getProviderCode(), ip, SSH_PORT, SSH_CONNECT_TIMEOUT_MS)) {
                        allSshOpen = false;
                        break;
                    }
                }
            }
            if (allSshOpen) {
                completeSuccess(op, vms);
                return;
            }
            long probeElapsedSeconds = Duration.between(probeStart, now).getSeconds();
            long probeLimitSeconds = Math.max(1, properties.getOperation().getSshProbeTimeoutMinutes()) * 60L;
            if (probeElapsedSeconds >= probeLimitSeconds) {
                failOperation(op, vms, OperationErrorCode.TIMEOUT, "云主机已运行但 SSH 22 端口探测超时");
                return;
            }
        }

        if (isOverallTimedOut(op, now)) {
            failOperation(op, vms, OperationErrorCode.TIMEOUT, "创建云主机操作超时");
        } else {
            operationService.touch(op.getId());
        }
    }

    private void evaluatePowerVm(CloudOperation op,
                                 List<CloudVm> vms,
                                 Map<String, VmInstance> providerMap,
                                 Instant now) {
        VmInstance inst = op.getResourceId() != null ? providerMap.get(op.getResourceId()) : null;
        if (inst != null && vms != null) {
            for (CloudVm vm : vms) {
                syncVmFromProvider(vm, inst);
            }
        }
        String target = op.getTargetStatus();
        if (inst != null && inst.getStatus() != null && target != null && target.equals(inst.getStatus().name())) {
            completeSuccess(op, vms);
            return;
        }
        if (isOverallTimedOut(op, now)) {
            failOperation(op, vms, OperationErrorCode.TIMEOUT, "云主机操作超时，未达到目标状态: " + target);
        } else {
            operationService.touch(op.getId());
        }
    }

    private void evaluateDeleteVm(CloudOperation op,
                                  List<CloudVm> vms,
                                  Map<String, VmInstance> providerMap,
                                  Instant now) {
        VmInstance inst = op.getResourceId() != null ? providerMap.get(op.getResourceId()) : null;
        if (inst == null || inst.getStatus() == VmStatus.TERMINATED) {
            List<Long> vmIds = extractIds(vms);
            if (!vmIds.isEmpty()) {
                vmDao.updateStatusByIds(vmIds, VmStatus.TERMINATED.name(), null);
            }
            sshProbeStartedAt.remove(op.getId());
            operationService.markSuccess(op.getId(), null);
            log.info("异步操作完成: opId={}, action={}, provider={}", op.getId(), op.getAction(), op.getProviderCode());
            return;
        }
        if (vms != null) {
            for (CloudVm vm : vms) {
                syncVmFromProvider(vm, inst);
            }
        }
        if (isOverallTimedOut(op, now)) {
            failOperation(op, vms, OperationErrorCode.TIMEOUT, "销毁云主机操作超时");
        } else {
            operationService.touch(op.getId());
        }
    }

    private void syncVmFromProvider(CloudVm vm, VmInstance inst) {
        CloudVm patch = new CloudVm();
        patch.setId(vm.getId());
        if (inst.getStatus() != null) {
            patch.setStatus(inst.getStatus().name());
            vm.setStatus(inst.getStatus().name());
        }
        if (inst.getName() != null) {
            patch.setInstanceName(inst.getName());
        }
        if (inst.getPrivateIp() != null) {
            patch.setPrivateIp(inst.getPrivateIp());
            vm.setPrivateIp(inst.getPrivateIp());
        }
        if (inst.getPublicIp() != null) {
            patch.setPublicIp(inst.getPublicIp());
        }
        if (inst.getCpu() != null) {
            patch.setCpu(inst.getCpu());
        }
        if (inst.getMemoryGb() != null) {
            patch.setMemoryGb(inst.getMemoryGb());
        }
        if (inst.getDiskGb() != null) {
            patch.setDiskGb(inst.getDiskGb());
        }
        if (inst.getZoneId() != null) {
            patch.setZoneId(inst.getZoneId());
        }
        if (inst.getSubnetId() != null) {
            patch.setSubnetId(inst.getSubnetId());
        }
        if (inst.getVpcId() != null) {
            patch.setVpcId(inst.getVpcId());
        }
        if (inst.getOsType() != null) {
            patch.setOsType(inst.getOsType());
        }
        vmDao.updateSelective(patch);
    }

    private void completeSuccess(CloudOperation op, List<CloudVm> vms) {
        sshProbeStartedAt.remove(op.getId());
        List<Long> vmIds = extractIds(vms);
        if (!vmIds.isEmpty()) {
            vmDao.clearTargetStatusByIds(vmIds);
        }
        operationService.markSuccess(op.getId(), null);
        log.info("异步操作完成: opId={}, action={}, provider={}", op.getId(), op.getAction(), op.getProviderCode());
    }

    private void failOperation(CloudOperation op, List<CloudVm> vms, String errorCode, String message) {
        sshProbeStartedAt.remove(op.getId());
        List<Long> vmIds = extractIds(vms);
        if (!vmIds.isEmpty()) {
            vmDao.clearTargetStatusByIds(vmIds);
        }
        operationService.markFailed(op.getId(), errorCode, message, null);
        log.warn("异步操作失败: opId={}, action={}, errorCode={}, message={}",
                op.getId(), op.getAction(), errorCode, message);
    }

    private void failGroup(List<CloudOperation> ops, String errorCode, String message) {
        for (CloudOperation op : ops) {
            failOperation(op, loadTargetVms(op), errorCode, message);
        }
    }

    private List<CloudVm> loadTargetVms(CloudOperation op) {
        if (OperationAction.CREATE_VM.name().equals(op.getAction())) {
            Map<Long, CloudVm> merged = new LinkedHashMap<Long, CloudVm>();
            List<CloudVm> batch = vmDao.selectByCreateOperationId(op.getId());
            if (batch != null) {
                for (CloudVm vm : batch) {
                    if (vm != null && vm.getId() != null) {
                        merged.put(vm.getId(), vm);
                    }
                }
            }
            // 幂等重试复用既有行时，那一行的 create_operation_id 仍属于首次创建的操作；
            // 这里按操作结果里记录的 vmIds 回退跟踪，否则该操作永远等不到虚机就绪、只能等到超时
            List<Long> resultIds = OperationService.extractVmIds(op.getResultJson());
            if (resultIds != null && resultIds.size() > merged.size()) {
                List<CloudVm> reused = vmDao.selectByIds(resultIds);
                if (reused != null) {
                    for (CloudVm vm : reused) {
                        if (vm != null && vm.getId() != null && !merged.containsKey(vm.getId())) {
                            merged.put(vm.getId(), vm);
                        }
                    }
                }
            }
            if (!merged.isEmpty()) {
                return new ArrayList<CloudVm>(merged.values());
            }
        }
        if (op.getResourceId() != null && !op.getResourceId().isEmpty()) {
            CloudVm single = vmDao.selectByCloudId(op.getProviderCode(), op.getRegionId(), op.getResourceId());
            if (single != null) {
                return Collections.singletonList(single);
            }
        }
        return Collections.emptyList();
    }

    private boolean isOverallTimedOut(CloudOperation op, Instant now) {
        return isCreateTimeTimedOut(op, now);
    }

    private boolean isStsExpired(CloudCredential cred, Instant now) {
        return cred.getAuthType() == CredentialAuthType.STS_TOKEN
                && cred.getTokenExpiration() != null
                && !cred.getTokenExpiration().toInstant().isAfter(now);
    }

    private static List<Long> extractIds(List<CloudVm> vms) {
        if (vms == null || vms.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> ids = new ArrayList<Long>(vms.size());
        for (CloudVm vm : vms) {
            if (vm.getId() != null) {
                ids.add(vm.getId());
            }
        }
        return ids;
    }

    private static final class GroupKey {
        final Long credentialId;
        final String regionId;
        final String providerCode;

        GroupKey(Long credentialId, String regionId, String providerCode) {
            this.credentialId = credentialId;
            this.regionId = regionId;
            this.providerCode = providerCode;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof GroupKey)) {
                return false;
            }
            GroupKey other = (GroupKey) o;
            return Objects.equals(credentialId, other.credentialId)
                    && Objects.equals(regionId, other.regionId)
                    && Objects.equals(providerCode, other.providerCode);
        }

        @Override
        public int hashCode() {
            return Objects.hash(credentialId, regionId, providerCode);
        }
    }
}
