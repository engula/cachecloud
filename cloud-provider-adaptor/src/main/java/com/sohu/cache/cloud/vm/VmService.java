package com.sohu.cache.cloud.vm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.network.NetworkService;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.operation.OperationService;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.InstanceCatalogService;
import com.sohu.cache.cloud.provider.MetadataService;
import com.sohu.cache.cloud.provider.PriceTable;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.docker.DockerCloudProvider;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.RunVmRequest;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.provider.model.Zone;
import com.sohu.cache.cloud.security.HmacSigner;
import com.sohu.cache.cloud.vm.dao.CloudVmDao;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.EstimateVmResponse;
import com.sohu.cache.cloud.vm.dto.LaunchSettingVO;
import com.sohu.cache.cloud.vm.dto.SyncVmRequest;
import com.sohu.cache.cloud.vm.dto.SyncVmResponse;
import com.sohu.cache.cloud.vm.dto.VmVO;
import com.sohu.cache.cloud.vm.entity.CloudVm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 云主机生命周期服务：创建/估算（含多可用区主从亲和规划与启动规则校验）、查询/刷新、全量同步纳管、开机/关机/重启/销毁与主机池状态回写
 */
@Service
public class VmService {

    private static final Logger log = LoggerFactory.getLogger(VmService.class);
    private static final Set<String> VALID_HOST_POOL_STATUSES = new HashSet<String>(
            Arrays.asList("REGISTERED", "REMOVED"));

    private final CloudVmDao vmDao;
    private final CredentialService credentialService;
    private final CloudProviderRegistry providerRegistry;
    private final MetadataService metadataService;
    private final InstanceCatalogService catalogService;
    private final NetworkService networkService;
    private final LaunchSettingService launchSettingService;
    private final ZonePlanner zonePlanner;
    private final LaunchRequestValidator launchValidator;
    private final InstanceSpecSelector specSelector;
    private final PriceTable priceTable;
    private final NetworkGuard networkGuard;
    private final OperationService operationService;
    private final VmBootstrapService bootstrapService;
    private final VmRules vmRules;
    private final CpaProperties properties;
    private final ObjectMapper objectMapper;

    @Autowired
    public VmService(CloudVmDao vmDao,
                     CredentialService credentialService,
                     CloudProviderRegistry providerRegistry,
                     MetadataService metadataService,
                     InstanceCatalogService catalogService,
                     NetworkService networkService,
                     LaunchSettingService launchSettingService,
                     ZonePlanner zonePlanner,
                     LaunchRequestValidator launchValidator,
                     InstanceSpecSelector specSelector,
                     PriceTable priceTable,
                     NetworkGuard networkGuard,
                     OperationService operationService,
                     VmBootstrapService bootstrapService,
                     VmRules vmRules,
                     CpaProperties properties) {
        this.vmDao = vmDao;
        this.credentialService = credentialService;
        this.providerRegistry = providerRegistry;
        this.metadataService = metadataService;
        this.catalogService = catalogService;
        this.networkService = networkService;
        this.launchSettingService = launchSettingService;
        this.zonePlanner = zonePlanner == null ? new ZonePlanner() : zonePlanner;
        this.launchValidator = launchValidator == null ? new LaunchRequestValidator() : launchValidator;
        this.specSelector = specSelector == null ? new InstanceSpecSelector() : specSelector;
        this.priceTable = priceTable;
        this.networkGuard = networkGuard;
        this.operationService = operationService;
        this.bootstrapService = bootstrapService;
        this.vmRules = vmRules;
        this.properties = properties;
        this.objectMapper = new ObjectMapper();
    }

    public VmService(CloudVmDao vmDao,
                     CredentialService credentialService,
                     CloudProviderRegistry providerRegistry,
                     MetadataService metadataService,
                     OperationService operationService,
                     VmBootstrapService bootstrapService,
                     VmRules vmRules,
                     CpaProperties properties) {
        this(vmDao, credentialService, providerRegistry, metadataService, null, null, null,
                new ZonePlanner(), new LaunchRequestValidator(), new InstanceSpecSelector(), null, null,
                operationService, bootstrapService, vmRules, properties);
    }

    public EstimateVmResponse estimate(CreateVmRequest req) {
        ResolvedLaunch launch = validateAndResolveLaunch(req, false);
        List<EstimateVmResponse.ZoneAssignment> assignments =
                new ArrayList<EstimateVmResponse.ZoneAssignment>(launch.slots.size());
        for (ResolvedSlot slot : launch.slots) {
            assignments.add(new EstimateVmResponse.ZoneAssignment(
                    slot.slotIndex, slot.placementRole, slot.shardIndex,
                    slot.zoneId, slot.subnet.getSubnetId()));
        }
        Double monthly = computeProjectedMonthlyCost(launch);
        return new EstimateVmResponse(launch.spec, assignments, monthly, launch.warnings);
    }

    public OperationVO create(CreateVmRequest req, String createdBy) {
        ResolvedLaunch launch = validateAndResolveLaunch(req, true);
        warnSshModeOverrideIgnored(req);
        ResolvedSlot firstSlot = launch.slots.get(0);
        Subnet firstSubnet = firstSlot.subnet;
        String safeRequestJson = bootstrapService.buildSafeRequestJson(
                req, launch.spec, launch.regionId, launch.vpcId, firstSlot.zoneId, firstSubnet.getSubnetId(),
                launch.warnings);

        int totalDiskGb = launch.systemDiskGb + launch.dataDiskGb;
        String namePrefix = isBlank(req.getNamePrefix()) ? "cpa-vm-" : req.getNamePrefix().trim();

        return operationService.submit(
                OperationAction.CREATE_VM,
                launch.credential.getId(),
                launch.credential.getProviderCode(),
                launch.regionId,
                null,
                null,
                safeRequestJson,
                createdBy,
                op -> {
                    // 0. 密钥对与安全组准备放在操作引擎内执行，失败会被记录到该操作上
                    SshKeyPairRef keyPair = bootstrapService.ensureSshKeyPair(launch.credential, launch.regionId);
                    String sgId = isBlank(req.getSecurityGroupId())
                            ? bootstrapService.ensureSecurityGroup(launch.credential, launch.regionId,
                            launch.vpcId, collectSubnetCidrs(launch.slots))
                            : req.getSecurityGroupId().trim();
                    String extraJson = bootstrapService.buildVmExtraJson(keyPair, sgId);
                    String userDataBase64 = bootstrapService.renderUserDataBase64(launch.credential.getProviderCode());

                    // 1. 按规划槽位预插全部 PENDING cloud_vm 行并按 (zoneId, subnetId, placementRole) 分组
                    List<Long> allVmIds = new ArrayList<Long>(launch.slots.size());
                    Map<String, LaunchGroup> groups = new LinkedHashMap<String, LaunchGroup>();
                    for (ResolvedSlot slot : launch.slots) {
                        CloudVm vm = new CloudVm();
                        vm.setCredentialId(launch.credential.getId());
                        vm.setProviderCode(launch.credential.getProviderCode());
                        vm.setRegionId(launch.regionId);
                        vm.setZoneId(slot.zoneId);
                        vm.setInstanceId(null);
                        vm.setCreateOperationId(op.getId());
                        vm.setInstanceName(namePrefix + (slot.slotIndex + 1));
                        vm.setInstanceType(launch.spec.getInstanceType());
                        vm.setImageId(launch.resolvedImageId);
                        vm.setVpcId(launch.vpcId);
                        vm.setSubnetId(slot.subnet.getSubnetId());
                        vm.setStatus(VmStatus.PENDING.name());
                        vm.setTargetStatus(VmStatus.RUNNING.name());
                        vm.setChargeType(launch.chargeType);
                        vm.setCpu(launch.spec.getCpu());
                        vm.setMemoryGb(launch.spec.getMemoryGb());
                        vm.setDiskGb(totalDiskGb);
                        vm.setOsType(req.getOsType());
                        vm.setPlacementRole(slot.placementRole);
                        vm.setHostPoolStatus("NOT_REGISTERED");
                        vm.setManaged(1);
                        vm.setExtraJson(extraJson);
                        vmDao.insert(vm);
                        allVmIds.add(vm.getId());

                        String gKey = slot.zoneId + "|" + slot.subnet.getSubnetId() + "|" + slot.placementRole;
                        LaunchGroup group = groups.get(gKey);
                        if (group == null) {
                            group = new LaunchGroup(slot.zoneId, slot.subnet.getSubnetId(), slot.placementRole);
                            groups.put(gKey, group);
                        }
                        group.vmIds.add(vm.getId());
                    }

                    // 2. 逐组调用云厂商 runInstances；若后续分组失败，保留已创建的实例行并清理未创建的空行
                    List<Long> createdVmIds = new ArrayList<Long>(allVmIds.size());
                    List<String> createdInstanceIds = new ArrayList<String>(allVmIds.size());
                    int groupIdx = 0;
                    for (LaunchGroup group : groups.values()) {
                        groupIdx++;
                        RunVmRequest runReq = new RunVmRequest();
                        runReq.setRegionId(launch.regionId);
                        runReq.setZoneId(group.zoneId);
                        runReq.setInstanceType(launch.spec.getInstanceType());
                        runReq.setImageId(launch.resolvedImageId);
                        runReq.setVpcId(launch.vpcId);
                        runReq.setSubnetId(group.subnetId);
                        runReq.setSecurityGroupId(sgId);
                        runReq.setCount(group.vmIds.size());
                        runReq.setNamePrefix(namePrefix);
                        runReq.setSystemDiskGb(launch.systemDiskGb);
                        runReq.setDataDiskGb(launch.dataDiskGb);
                        runReq.setAssignPublicIp(Boolean.TRUE.equals(req.getAssignPublicIp()));
                        runReq.setUserData(userDataBase64);
                        runReq.setSshKeyPairName(keyPair != null ? keyPair.getName() : null);
                        runReq.setChargeType(launch.chargeType);
                        runReq.setPlacementRole(group.placementRole);
                        runReq.setAffinityGroup(req.getAffinityGroup());
                        runReq.setOsType(req.getOsType());
                        runReq.setRootDeviceName(launch.rootDeviceName);
                        runReq.setVmIds(group.vmIds);

                        Map<String, String> tags = new LinkedHashMap<String, String>();
                        if (req.getTags() != null) {
                            tags.putAll(req.getTags());
                        }
                        tags.put("cpa:zone", group.zoneId);
                        tags.put("cpa:role", group.placementRole.toLowerCase());
                        if (!isBlank(req.getAffinityGroup())) {
                            tags.put("cpa:affinity-group", req.getAffinityGroup().trim());
                        }
                        runReq.setTags(tags);

                        // 每组（zoneId, subnetId, placementRole）携带独立序号 groupIdx，避免同可用区多子网 clientToken 碰撞且严格 <= 64 字符
                        String clientToken = buildGroupClientToken(op.getId(), groupIdx, group, launch,
                                req.getIdempotencyKey());
                        List<String> instanceIds;
                        try {
                            instanceIds = launch.provider.runInstances(launch.credential, runReq, clientToken);
                        } catch (RuntimeException ex) {
                            cleanupUnbackedAndHandlePartial(launch, allVmIds, createdVmIds, createdInstanceIds, ex);
                            throw ex;
                        }

                        int returned = instanceIds == null ? 0 : instanceIds.size();
                        if (returned != group.vmIds.size()) {
                            int keptCount = Math.min(returned, group.vmIds.size());
                            try {
                                backfillGroup(launch, group, instanceIds, keptCount, req.getIdempotencyKey(),
                                        createdVmIds, createdInstanceIds);
                            } catch (RuntimeException ex) {
                                // 回填失败（例如实例 ID 撞唯一键）时必须清理未落实例的行，否则它们永远停留在 PENDING
                                cleanupUnbackedAndHandlePartial(launch, allVmIds, createdVmIds, createdInstanceIds, ex);
                                throw ex;
                            }
                            ProviderException mismatch = new ProviderException(launch.credential.getProviderCode(),
                                    "InstanceCountMismatch",
                                    "云厂商返回实例数量不匹配: 期望 " + group.vmIds.size() + "，实际 " + returned);
                            cleanupUnbackedAndHandlePartial(launch, allVmIds, createdVmIds, createdInstanceIds, mismatch);
                            throw mismatch;
                        }

                        try {
                            backfillGroup(launch, group, instanceIds, group.vmIds.size(), req.getIdempotencyKey(),
                                    createdVmIds, createdInstanceIds);
                        } catch (RuntimeException ex) {
                            cleanupUnbackedAndHandlePartial(launch, allVmIds, createdVmIds, createdInstanceIds, ex);
                            throw ex;
                        }
                    }

                    String singleResourceId = createdVmIds.size() == 1 ? createdInstanceIds.get(0) : null;
                    String resultJson = buildCreateResultJson(createdVmIds, createdInstanceIds);
                    return OperationService.SyncOutcome.batch(singleResourceId, createdVmIds, resultJson);
                }
        );
    }

    /**
     * 逐个回填本组前 count 个实例 ID，并把跟踪的行 id 与实例 id 记入结果
     */
    private void backfillGroup(ResolvedLaunch launch,
                               LaunchGroup group,
                               List<String> instanceIds,
                               int count,
                               String idempotencyKey,
                               List<Long> createdVmIds,
                               List<String> createdInstanceIds) {
        for (int i = 0; i < count; i++) {
            Long trackedId = backfillInstanceId(launch, group, group.vmIds.get(i),
                    instanceIds.get(i), idempotencyKey);
            createdVmIds.add(trackedId);
            createdInstanceIds.add(instanceIds.get(i));
        }
    }

    /**
     * 回填云厂商返回的实例 ID。
     *
     * <p>同一幂等键重试时云厂商按同一个 clientToken 返回**同一批实例**，回填会撞上
     * {@code uk_instance(provider_code, region_id, instance_id)} 唯一键。此时复用已存在的行
     * （删除本次新建的冗余行），轮询器通过操作结果里的 {@code vmIds} 继续跟踪既有行，
     * 重试因此能正常完成（202）而不是 500，也不会留下永远停留在 {@code PENDING} 的孤儿行。</p>
     *
     * <p>无法判定为同一次创建的情况（没有幂等键、冲突的不是同一个实例、既有行属于另一次创建、
     * 既有行已销毁）必须原样抛出重复键异常，不能静默合并两次不同的创建。</p>
     *
     * @return 轮询器应当跟踪的 {@code cloud_vm} 行 id（复用时为既有行的 id）
     */
    private Long backfillInstanceId(ResolvedLaunch launch,
                                    LaunchGroup group,
                                    Long vmId,
                                    String instanceId,
                                    String idempotencyKey) {
        CloudVm patch = new CloudVm();
        patch.setId(vmId);
        patch.setInstanceId(instanceId);
        try {
            vmDao.updateSelective(patch);
            return vmId;
        } catch (DuplicateKeyException ex) {
            return reuseExistingRow(launch, group, vmId, instanceId, idempotencyKey, ex);
        }
    }

    /**
     * 重复键冲突时复用已存在的实例行；不可复用时原样抛出重复键异常
     */
    private Long reuseExistingRow(ResolvedLaunch launch,
                                  LaunchGroup group,
                                  Long vmId,
                                  String instanceId,
                                  String idempotencyKey,
                                  DuplicateKeyException ex) {
        if (isBlank(idempotencyKey)) {
            // 没有幂等键：两次不同的创建撞到同一个实例 ID 属于真实冲突，必须报错
            throw ex;
        }
        CloudVm existing = vmDao.selectByCloudId(launch.credential.getProviderCode(), launch.regionId, instanceId);
        if (existing == null || existing.getId() == null) {
            // 冲突并非同一个实例造成（其它唯一键），必须暴露给调用方
            throw ex;
        }
        if (VmStatus.TERMINATED.name().equals(existing.getStatus())) {
            // 既有行已销毁，不能复用
            throw ex;
        }
        if (!isSameLaunch(existing, launch, group)) {
            // 既有行属于另一次创建（机型/镜像/网络位置不同），不能静默合并
            throw ex;
        }
        // 复用既有行：本次新建的冗余 PENDING 行必须删除，否则它永远停留在 PENDING 成为孤儿行
        vmDao.deleteByIds(Collections.singletonList(vmId));
        log.info("幂等重试复用已存在的云主机行: instanceId={}, existingRowId={}, discardedRowId={}",
                instanceId, existing.getId(), vmId);
        return existing.getId();
    }

    /**
     * 既有行是否属于同一次创建（机型/镜像/VPC/子网/可用区一致；既有行为空时无法判定，视为一致）
     */
    private static boolean isSameLaunch(CloudVm existing, ResolvedLaunch launch, LaunchGroup group) {
        return matchesIfPresent(existing.getInstanceType(), launch.spec.getInstanceType())
                && matchesIfPresent(existing.getImageId(), launch.resolvedImageId)
                && matchesIfPresent(existing.getVpcId(), launch.vpcId)
                && matchesIfPresent(existing.getSubnetId(), group.subnetId)
                && matchesIfPresent(existing.getZoneId(), group.zoneId);
    }

    private static boolean matchesIfPresent(String existingValue, String expectedValue) {
        if (isBlank(existingValue)) {
            return true;
        }
        if (expectedValue == null) {
            return false;
        }
        return existingValue.trim().equals(expectedValue.trim());
    }

    /**
     * SSH 模式由运维配置 cpa.bootstrap.ssh-mode 决定，请求中的 sshMode 会被忽略并记录
     */
    private void warnSshModeOverrideIgnored(CreateVmRequest req) {
        if (req == null || isBlank(req.getSshMode())) {
            return;
        }
        String requested = req.getSshMode().trim();
        String configured = bootstrapService.effectiveSshMode();
        if (!requested.equalsIgnoreCase(configured)) {
            log.warn("请求中的 sshMode={} 已被忽略，实际生效模式为运维配置的 cpa.bootstrap.ssh-mode={}",
                    requested, configured);
        }
    }

    private void cleanupUnbackedAndHandlePartial(ResolvedLaunch launch,
                                                 List<Long> allVmIds,
                                                 List<Long> createdVmIds,
                                                 List<String> createdInstanceIds,
                                                 RuntimeException ex) {
        Set<Long> createdSet = new HashSet<Long>(createdVmIds);
        List<Long> unbacked = new ArrayList<Long>();
        for (Long id : allVmIds) {
            if (!createdSet.contains(id)) {
                unbacked.add(id);
            }
        }
        if (!unbacked.isEmpty()) {
            vmDao.deleteByIds(unbacked);
        }
        if (!createdVmIds.isEmpty()) {
            vmDao.clearTargetStatusByIds(createdVmIds);
            // 幸存实例必须落到真实状态（或 UNKNOWN），否则会永远停留在 PENDING
            markSurvivingInstanceStatus(launch, createdVmIds, createdInstanceIds);
        }
        if (ex instanceof ProviderException && !createdVmIds.isEmpty()) {
            String partialJson = buildCreateResultJson(createdVmIds, createdInstanceIds);
            throw OperationService.partialFailure((ProviderException) ex, partialJson);
        }
        if (ex instanceof ProviderException && createdVmIds.isEmpty() && "InstanceCountMismatch".equals(((ProviderException) ex).getProviderErrorCode())) {
            throw OperationService.partialFailure((ProviderException) ex, null);
        }
    }

    /**
     * 部分创建失败时按云上真实状态回填幸存实例（查不到时置 UNKNOWN），避免其永远停留在 PENDING
     */
    private void markSurvivingInstanceStatus(ResolvedLaunch launch,
                                             List<Long> createdVmIds,
                                             List<String> createdInstanceIds) {
        Map<String, List<Long>> idsByStatus = new LinkedHashMap<String, List<Long>>();
        for (int i = 0; i < createdVmIds.size(); i++) {
            String status = VmStatus.UNKNOWN.name();
            if (i < createdInstanceIds.size()) {
                String instanceId = createdInstanceIds.get(i);
                try {
                    VmInstance inst = launch.provider.getInstance(launch.credential, launch.regionId, instanceId);
                    if (inst != null && inst.getStatus() != null) {
                        status = inst.getStatus().name();
                    }
                } catch (RuntimeException ex) {
                    log.warn("部分创建失败后查询实例真实状态失败，按 UNKNOWN 记录: instanceId={}", instanceId);
                }
            }
            List<Long> ids = idsByStatus.get(status);
            if (ids == null) {
                ids = new ArrayList<Long>();
                idsByStatus.put(status, ids);
            }
            ids.add(createdVmIds.get(i));
        }
        for (Map.Entry<String, List<Long>> entry : idsByStatus.entrySet()) {
            vmDao.updateStatusByIds(entry.getValue(), entry.getKey(), null);
        }
    }

    public PageResult<VmVO> page(Long credentialId,
                                 String regionId,
                                 String zoneId,
                                 String placementRole,
                                 String status,
                                 String ip,
                                 String hostPoolStatus,
                                 int page,
                                 int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(200, Math.max(1, size));
        int offset = (safePage - 1) * safeSize;

        long total = vmDao.countPage(credentialId, regionId, zoneId, placementRole, status, ip, hostPoolStatus);
        List<CloudVm> rows = total == 0
                ? Collections.<CloudVm>emptyList()
                : vmDao.selectPage(credentialId, regionId, zoneId, placementRole, status, ip, hostPoolStatus, offset, safeSize);
        List<VmVO> items = new ArrayList<VmVO>(rows.size());
        for (CloudVm row : rows) {
            items.add(toVo(row));
        }
        return PageResult.of(total, safePage, safeSize, items);
    }

    public VmVO get(Long id, boolean refresh) {
        CloudVm vm = requireVm(id);
        if (refresh && !isBlank(vm.getInstanceId())) {
            CloudCredential cred = credentialService.loadDto(vm.getCredentialId());
            CloudProvider provider = providerRegistry.get(vm.getProviderCode());
            VmInstance inst = provider.getInstance(cred, vm.getRegionId(), vm.getInstanceId());
            if (inst != null) {
                // 云厂商无法区分「已停止」与「正在销毁」，用行自身的 target_status 消歧
                applyProviderInstance(vm, inst, null,
                        resolveStatusByTarget(vm.getTargetStatus(), inst.getStatus()));
            } else if (isDeletionInFlight(vm)) {
                vmDao.updateStatusByIds(Collections.singletonList(vm.getId()), VmStatus.TERMINATED.name(), null);
                vm.setStatus(VmStatus.TERMINATED.name());
                vm.setTargetStatus(null);
            } else if (!VmStatus.TERMINATED.name().equals(vm.getStatus())) {
                vmDao.updateStatusByIds(Collections.singletonList(vm.getId()), VmStatus.UNKNOWN.name(), null);
                vm.setStatus(VmStatus.UNKNOWN.name());
                vm.setTargetStatus(null);
            }
        }
        return toVo(vm);
    }

    /**
     * 销毁动作是否进行中：行状态为 TERMINATING，或目标状态是销毁终态（TERMINATED）
     */
    private static boolean isDeletionInFlight(CloudVm vm) {
        return VmStatus.TERMINATING.name().equals(vm.getStatus())
                || VmStatus.TERMINATING.name().equals(vm.getTargetStatus())
                || VmStatus.TERMINATED.name().equals(vm.getTargetStatus());
    }

    /**
     * 用行自身的 target_status 消歧云厂商状态：
     * 删除动作进行中（目标状态为 TERMINATED / TERMINATING）时，云厂商报的 STOPPING、STOPPED 甚至 UNKNOWN
     * 实际含义都是「正在销毁」，必须报 TERMINATING，否则实例消失后虚机会被误判为 UNKNOWN。
     * 目标状态与销毁无关时返回 null（保持云厂商原始状态）。
     */
    private static String resolveStatusByTarget(String targetStatus, VmStatus providerStatus) {
        if (!VmStatus.TERMINATING.name().equals(targetStatus)
                && !VmStatus.TERMINATED.name().equals(targetStatus)) {
            return null;
        }
        if (providerStatus == VmStatus.TERMINATED) {
            return VmStatus.TERMINATED.name();
        }
        return VmStatus.TERMINATING.name();
    }

    public VmVO getByIp(String ip) {
        if (isBlank(ip)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "IP 不能为空");
        }
        CloudVm vm = vmDao.selectByPrivateIp(ip.trim());
        if (vm == null) {
            throw new CpaException(ErrorCode.NOT_FOUND, "未找到该内网 IP 对应的活跃云主机: " + ip);
        }
        return toVo(vm);
    }

    public SyncVmResponse sync(SyncVmRequest req) {
        CloudCredential cred = credentialService.loadDto(req.getCredentialId());
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());

        VmFilter filter = new VmFilter();
        if (!isBlank(req.getVpcId())) {
            filter.setVpcId(req.getVpcId().trim());
        }
        List<VmInstance> providerInstances = provider.listInstances(cred, req.getRegionId().trim(), filter);
        if (providerInstances == null) {
            providerInstances = Collections.emptyList();
        }

        List<CloudVm> existingRows = vmDao.selectByCredentialAndRegion(cred.getId(), req.getRegionId().trim());
        Map<String, CloudVm> existingByInstanceId = new HashMap<String, CloudVm>();
        List<CloudVm> orphanRows = new ArrayList<CloudVm>();
        if (existingRows != null) {
            for (CloudVm row : existingRows) {
                if (!isBlank(req.getVpcId()) && !req.getVpcId().trim().equals(row.getVpcId())) {
                    continue;
                }
                if (!isBlank(row.getInstanceId())) {
                    existingByInstanceId.put(row.getInstanceId(), row);
                } else {
                    // 创建过程崩溃残留的空 instance_id 行，待与云上真实实例对账
                    orphanRows.add(row);
                }
            }
        }

        int synced = 0;
        int adopted = 0;
        int terminated = 0;
        Set<String> seenIds = new HashSet<String>();

        String regionId = req.getRegionId().trim();
        for (VmInstance inst : providerInstances) {
            if (inst == null || isBlank(inst.getInstanceId())) {
                continue;
            }
            seenIds.add(inst.getInstanceId());
            CloudVm existing = existingByInstanceId.get(inst.getInstanceId());
            if (existing == null) {
                // 避免受 vpcId 过滤或跨凭证同账号影响触发 uk_instance(provider_code, region_id, instance_id) 唯一键冲突
                existing = vmDao.selectByCloudId(cred.getProviderCode(), regionId, inst.getInstanceId());
            }
            if (existing != null) {
                applyProviderInstance(existing, inst);
                synced++;
            } else {
                CloudVm orphan = matchOrphanRow(orphanRows, inst);
                if (orphan != null) {
                    // 与崩溃残留的空 instance_id 行对账，避免同一台物理虚机出现两行记录
                    applyProviderInstance(orphan, inst, inst.getInstanceId());
                    synced++;
                    continue;
                }
                CloudVm adoptedRow = new CloudVm();
                adoptedRow.setCredentialId(cred.getId());
                adoptedRow.setProviderCode(cred.getProviderCode());
                adoptedRow.setRegionId(regionId);
                adoptedRow.setZoneId(isBlank(inst.getZoneId()) ? "unknown" : inst.getZoneId());
                adoptedRow.setInstanceId(inst.getInstanceId());
                adoptedRow.setInstanceName(inst.getName());
                adoptedRow.setInstanceType(inst.getInstanceType());
                adoptedRow.setImageId(inst.getImageId());
                adoptedRow.setVpcId(inst.getVpcId());
                adoptedRow.setSubnetId(inst.getSubnetId());
                adoptedRow.setPrivateIp(inst.getPrivateIp());
                adoptedRow.setPublicIp(inst.getPublicIp());
                adoptedRow.setStatus(inst.getStatus() != null ? inst.getStatus().name() : VmStatus.UNKNOWN.name());
                adoptedRow.setChargeType(isBlank(inst.getChargeType()) ? "PostPaid" : inst.getChargeType());
                adoptedRow.setCpu(inst.getCpu());
                adoptedRow.setMemoryGb(inst.getMemoryGb());
                adoptedRow.setDiskGb(inst.getDiskGb());
                adoptedRow.setOsType(inst.getOsType());
                adoptedRow.setPlacementRole(isBlank(inst.getPlacementRole()) ? "ANY" : inst.getPlacementRole());
                adoptedRow.setHostPoolStatus("NOT_REGISTERED");
                adoptedRow.setManaged(0);
                vmDao.insert(adoptedRow);
                adopted++;
            }
        }

        for (Map.Entry<String, CloudVm> entry : existingByInstanceId.entrySet()) {
            if (seenIds.contains(entry.getKey())) {
                continue;
            }
            CloudVm missing = entry.getValue();
            if (VmStatus.TERMINATED.name().equals(missing.getStatus())) {
                continue;
            }
            if (VmStatus.TERMINATING.name().equals(missing.getStatus())) {
                vmDao.updateStatusByIds(Collections.singletonList(missing.getId()), VmStatus.TERMINATED.name(), null);
                terminated++;
            } else if (isAdopted(missing)) {
                // 纳管行在云端已消失：推进到终态，避免陈旧行无限累积
                vmDao.updateStatusByIds(Collections.singletonList(missing.getId()), VmStatus.TERMINATED.name(), null);
                terminated++;
            } else {
                vmDao.updateStatusByIds(Collections.singletonList(missing.getId()), VmStatus.UNKNOWN.name(), null);
                synced++;
            }
        }

        log.info("同步云主机完成: credentialId={}, region={}, synced={}, adopted={}, terminated={}",
                cred.getId(), req.getRegionId(), synced, adopted, terminated);
        return new SyncVmResponse(synced, adopted, terminated);
    }

    public OperationVO start(Long id, String createdBy) {
        CloudVm vm = requireOperableVm(id);
        CloudCredential cred = credentialService.loadDto(vm.getCredentialId());
        CloudProvider provider = providerRegistry.get(vm.getProviderCode());

        return operationService.submit(
                OperationAction.START_VM,
                vm.getCredentialId(),
                vm.getProviderCode(),
                vm.getRegionId(),
                vm.getInstanceId(),
                vm.getCreateOperationId(),
                "{\"vmId\":" + vm.getId() + "}",
                createdBy,
                op -> {
                    provider.startInstance(cred, vm.getRegionId(), vm.getInstanceId());
                    vmDao.updateStatusByIds(Collections.singletonList(vm.getId()),
                            VmStatus.STARTING.name(), VmStatus.RUNNING.name());
                    return OperationService.SyncOutcome.single(vm.getInstanceId());
                }
        );
    }

    public OperationVO stop(Long id, boolean force, String createdBy) {
        CloudVm vm = requireOperableVm(id);
        CloudCredential cred = credentialService.loadDto(vm.getCredentialId());
        CloudProvider provider = providerRegistry.get(vm.getProviderCode());

        return operationService.submit(
                OperationAction.STOP_VM,
                vm.getCredentialId(),
                vm.getProviderCode(),
                vm.getRegionId(),
                vm.getInstanceId(),
                vm.getCreateOperationId(),
                "{\"vmId\":" + vm.getId() + ",\"force\":" + force + "}",
                createdBy,
                op -> {
                    provider.stopInstance(cred, vm.getRegionId(), vm.getInstanceId(), force);
                    vmDao.updateStatusByIds(Collections.singletonList(vm.getId()),
                            VmStatus.STOPPING.name(), VmStatus.STOPPED.name());
                    return OperationService.SyncOutcome.single(vm.getInstanceId());
                }
        );
    }

    public OperationVO reboot(Long id, boolean force, String createdBy) {
        CloudVm vm = requireOperableVm(id);
        CloudCredential cred = credentialService.loadDto(vm.getCredentialId());
        CloudProvider provider = providerRegistry.get(vm.getProviderCode());

        return operationService.submit(
                OperationAction.REBOOT_VM,
                vm.getCredentialId(),
                vm.getProviderCode(),
                vm.getRegionId(),
                vm.getInstanceId(),
                vm.getCreateOperationId(),
                "{\"vmId\":" + vm.getId() + ",\"force\":" + force + "}",
                createdBy,
                op -> {
                    provider.rebootInstance(cred, vm.getRegionId(), vm.getInstanceId(), force);
                    return OperationService.SyncOutcome.single(vm.getInstanceId());
                }
        );
    }

    public OperationVO delete(Long id, boolean force, boolean releaseDisks, String createdBy) {
        CloudVm vm = requireVm(id);
        if (vm.getManaged() == null || vm.getManaged() == 0) {
            throw new CpaException(ErrorCode.CONFLICT, "仅纳管的非托管云主机不允许通过适配器销毁");
        }
        if ("REGISTERED".equals(vm.getHostPoolStatus()) && !force) {
            throw new CpaException(ErrorCode.CONFLICT,
                    "云主机仍在 CacheCloud 主机池中（REGISTERED），请先从主机池下线或传入 force=true");
        }
        if (VmStatus.TERMINATED.name().equals(vm.getStatus())) {
            throw new CpaException(ErrorCode.CONFLICT, "云主机已处于 TERMINATED 状态");
        }
        if (isBlank(vm.getInstanceId())) {
            throw new CpaException(ErrorCode.CONFLICT, "云主机尚未完成创建，暂不允许销毁");
        }

        CloudCredential cred = credentialService.loadDto(vm.getCredentialId());
        CloudProvider provider = providerRegistry.get(vm.getProviderCode());

        return operationService.submit(
                OperationAction.DELETE_VM,
                vm.getCredentialId(),
                vm.getProviderCode(),
                vm.getRegionId(),
                vm.getInstanceId(),
                vm.getCreateOperationId(),
                "{\"vmId\":" + vm.getId() + ",\"force\":" + force + ",\"releaseDisks\":" + releaseDisks + "}",
                createdBy,
                op -> {
                    provider.deleteInstance(cred, vm.getRegionId(), vm.getInstanceId(), releaseDisks, force);
                    vmDao.updateStatusByIds(Collections.singletonList(vm.getId()),
                            VmStatus.TERMINATING.name(), VmStatus.TERMINATED.name());
                    if ("REGISTERED".equals(vm.getHostPoolStatus()) && force) {
                        vmDao.updateHostPoolStatus(vm.getId(), "REMOVED");
                    }
                    return OperationService.SyncOutcome.single(vm.getInstanceId());
                }
        );
    }

    public VmVO updateHostPool(Long id, String status) {
        CloudVm vm = requireVm(id);
        if (isBlank(status) || !VALID_HOST_POOL_STATUSES.contains(status.trim())) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "hostPoolStatus 仅允许 REGISTERED 或 REMOVED");
        }
        String normalized = status.trim();
        if ("REGISTERED".equals(normalized) && VmStatus.TERMINATED.name().equals(vm.getStatus())) {
            throw new CpaException(ErrorCode.CONFLICT, "已销毁的云主机不允许标记为 REGISTERED");
        }
        vmDao.updateHostPoolStatus(vm.getId(), normalized);
        vm.setHostPoolStatus(normalized);
        return toVo(vm);
    }

    private ResolvedLaunch validateAndResolveLaunch(CreateVmRequest req, boolean forCreate) {
        String regionId = req.getRegionId().trim();
        String vpcId = req.getVpcId().trim();

        // 0. 同 VPC 网络可达性守卫（在任何云 API 调用之前拦截跨 VPC 误操作）
        List<String> warnings = new ArrayList<String>();
        if (networkGuard != null) {
            Optional<String> netWarn = networkGuard.checkTargetVpc(regionId, vpcId);
            if (netWarn.isPresent()) {
                warnings.add(netWarn.get());
            }
        }

        CloudCredential cred = forCreate
                ? credentialService.loadDtoForWrite(req.getCredentialId())
                : credentialService.loadDto(req.getCredentialId());
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());

        // 1. 合并运行期启动默认配置（不覆盖调用方显式传参）
        String effectiveRoleHint = req.getZonePlan() != null ? "DATA" : req.getPlacementRole();
        LaunchSettingVO effSetting = launchSettingService == null
                ? null
                : launchSettingService.resolveEffective(cred.getId(), cred.getProviderCode(), regionId, effectiveRoleHint);

        CreateVmRequest effectiveReq = copyWithDefaults(req, effSetting);
        int count = effectiveReq.getCount() == null ? 1 : effectiveReq.getCount();
        String chargeType = isBlank(effectiveReq.getChargeType()) ? "PostPaid" : effectiveReq.getChargeType().trim();
        int systemDiskGb = effectiveReq.getSystemDiskGb() == null
                ? properties.getDocker().getDiskGb()
                : effectiveReq.getSystemDiskGb();
        int dataDiskGb = effectiveReq.getDataDiskGb() == null ? 0 : effectiveReq.getDataDiskGb();
        effectiveReq.setSystemDiskGb(systemDiskGb);
        effectiveReq.setDataDiskGb(dataDiskGb);

        // 2. 加载 VPC 下子网（优先 DB，缺失时回落云厂商实时列表）
        Map<String, Subnet> subnetsById = loadSubnetsForVpc(cred, provider, regionId, vpcId);

        // 2.1 请求只指定可用区时，回落到该可用区对应的默认子网（否则槽位会缺少 subnetId）
        if (effectiveReq.getZonePlan() == null
                && (effectiveReq.getZoneSubnets() == null || effectiveReq.getZoneSubnets().isEmpty())
                && !isBlank(effectiveReq.getZoneId())
                && isBlank(effectiveReq.getSubnetId())) {
            String defaultSubnet = resolveDefaultSubnetForZone(effSetting, effectiveReq.getZoneId(), subnetsById);
            if (defaultSubnet == null) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "可用区 " + effectiveReq.getZoneId() + " 没有匹配的默认子网，请在请求中显式指定 subnetId");
            }
            effectiveReq.setSubnetId(defaultSubnet);
        }

        // 3. 规划每个实例槽位的 (zoneId, subnetId, placementRole)
        String defaultZone = effSetting == null ? null : effSetting.getZoneId();
        List<ZonePlanner.VmPlacementSlot> plannedSlots = zonePlanner.planSlots(
                count,
                effectiveReq.getZonePlan(),
                effectiveReq.getZoneId(),
                effectiveReq.getSubnetId(),
                effectiveReq.getZoneSubnets(),
                effectiveReq.getPlacementRole(),
                defaultZone);

        // Docker 模式下允许 subnet-devnet 别名按槽位可用区映射至具体子网
        for (ZonePlanner.VmPlacementSlot slot : plannedSlots) {
            if (DockerCloudProvider.CODE.equals(cred.getProviderCode()) && "subnet-devnet".equals(slot.getSubnetId())) {
                Subnet matched = matchDockerAliasSubnet(subnetsById, slot.getZoneId());
                if (matched != null) {
                    slot.setSubnetId(matched.getSubnetId());
                    if (isBlank(slot.getZoneId())) {
                        slot.setZoneId(matched.getZoneId());
                    }
                }
            }
        }

        // 4. 加载目标区域的可用区集合、各规划可用区规格目录与镜像列表
        Set<String> validZones = new LinkedHashSet<String>();
        List<Zone> zones = metadataService.listZones(cred.getId(), regionId);
        if (zones != null) {
            for (Zone z : zones) {
                if (z != null && !isBlank(z.getZoneId())) {
                    validZones.add(z.getZoneId());
                }
            }
        }
        Set<String> queryZones = new LinkedHashSet<String>();
        for (ZonePlanner.VmPlacementSlot slot : plannedSlots) {
            Subnet sub = LaunchRequestValidator.resolveSubnet(subnetsById, slot.getSubnetId());
            String z = !isBlank(slot.getZoneId()) ? slot.getZoneId() : (sub == null ? "" : sub.getZoneId());
            queryZones.add(z == null ? "" : z);
        }
        if (queryZones.isEmpty()) {
            queryZones.add("");
        }
        Map<String, List<InstanceSpec>> catalogByZone = new LinkedHashMap<String, List<InstanceSpec>>();
        for (String z : queryZones) {
            List<InstanceSpec> specs = catalogService != null
                    ? catalogService.list(cred.getId(), regionId, isBlank(z) ? null : z)
                    : metadataService.listInstanceSpecs(cred.getId(), regionId, isBlank(z) ? null : z);
            catalogByZone.put(z, specs);
        }
        List<Image> images = metadataService.listImages(cred.getId(), regionId, null);

        // 5. 全量校验（estimate 允许省略 imageId；create 必须提供有效 imageId）
        if (!forCreate && isBlank(effectiveReq.getImageId())) {
            effectiveReq.setImageId(images != null && !images.isEmpty() ? images.get(0).getImageId() : "placeholder-for-estimate");
        }
        List<String> problems = launchValidator.validate(
                effectiveReq, plannedSlots, catalogByZone, images, subnetsById, validZones, vmRules);
        if (!problems.isEmpty()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, String.join("; ", problems),
                    Collections.<String, Object>singletonMap("problems", problems));
        }

        // 6. 解析实例规格（显式指定或通过 InstanceSpecSelector 默认链选择）
        String primaryCatalogZone = queryZones.iterator().next();
        List<InstanceSpec> primaryCatalog = catalogByZone.get(primaryCatalogZone);
        InstanceSpecSelector.SelectionResult sel = specSelector.select(
                primaryCatalog,
                effectiveReq.getInstanceType(),
                effSetting == null ? null : effSetting.getInstanceType(),
                null,
                vmRules.defaultInstanceType(cred.getProviderCode()),
                vmRules);
        if (!sel.isOk()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, withZone(primaryCatalogZone, sel.getMessage()));
        }
        if (sel.getWarning() != null) {
            // 默认机型在目标可用区不可用而发生降级时必须显式告警，避免运维无感知地换机器
            warnings.add(withZone(primaryCatalogZone, sel.getWarning()));
        }
        InstanceSpec spec = sel.getSpec();

        // 若多可用区部署且规格由选择器自动选出，再确认该规格在所有规划可用区均合规
        for (Map.Entry<String, List<InstanceSpec>> entry : catalogByZone.entrySet()) {
            InstanceSpecSelector.SelectionResult zoneCheck = specSelector.select(
                    entry.getValue(), spec.getInstanceType(), null, vmRules);
            if (!zoneCheck.isOk()) {
                throw new CpaException(ErrorCode.INVALID_PARAM, "可用区 " + entry.getKey() + " " + zoneCheck.getMessage());
            }
        }

        // 镜像 ID 归一化（支持按名称解析回真实 imageId）并校验自动选出规格与镜像架构匹配
        String resolvedImageId = effectiveReq.getImageId().trim();
        Image matchedImg = LaunchRequestValidator.findImage(images, resolvedImageId);
        String rootDeviceName = null;
        if (matchedImg != null) {
            resolvedImageId = matchedImg.getImageId();
            if (!isBlank(matchedImg.getArch()) && !isBlank(spec.getArch())
                    && !matchedImg.getArch().equalsIgnoreCase(spec.getArch())) {
                throw new CpaException(ErrorCode.INVALID_PARAM,
                        "镜像架构(" + matchedImg.getArch() + ")与实例规格 " + spec.getInstanceType()
                                + " 架构(" + spec.getArch() + ")不匹配");
            }
            // 镜像自带的根设备名透传给云厂商，避免厂商为每次创建额外查询一次镜像元数据
            if (!isBlank(matchedImg.getRootDeviceName())) {
                rootDeviceName = matchedImg.getRootDeviceName().trim();
            }
        }

        List<ResolvedSlot> resolvedSlots = new ArrayList<ResolvedSlot>(plannedSlots.size());
        for (ZonePlanner.VmPlacementSlot slot : plannedSlots) {
            Subnet sub = LaunchRequestValidator.resolveSubnet(subnetsById, slot.getSubnetId());
            String effectiveZone = !isBlank(slot.getZoneId()) ? slot.getZoneId().trim() : sub.getZoneId();
            resolvedSlots.add(new ResolvedSlot(slot.getSlotIndex(), slot.getPlacementRole(), slot.getShardIndex(), effectiveZone, sub));
        }

        return new ResolvedLaunch(cred, provider, regionId, vpcId, resolvedSlots, spec,
                resolvedImageId, rootDeviceName, chargeType, systemDiskGb, dataDiskGb, warnings);
    }

    /**
     * 收集本次规划中全部槽位所在子网的 CIDR（去重且保持顺序）：
     * 多可用区/多子网部署时每个子网都要放通，否则副本无法与主节点通信，CacheCloud 集群永远不会同步
     */
    private static List<String> collectSubnetCidrs(List<ResolvedSlot> slots) {
        List<String> cidrs = new ArrayList<String>();
        if (slots == null) {
            return cidrs;
        }
        for (ResolvedSlot slot : slots) {
            if (slot == null || slot.subnet == null) {
                continue;
            }
            String cidr = slot.subnet.getCidrBlock();
            if (isBlank(cidr)) {
                continue;
            }
            String trimmed = cidr.trim();
            if (!cidrs.contains(trimmed)) {
                cidrs.add(trimmed);
            }
        }
        return cidrs;
    }

    /**
     * 构建云厂商侧的 clientToken（幂等凭据）：
     * <ul>
     *   <li>未提供幂等键时保持既有语义：token 由操作 id 派生，每次 HTTP 请求都不同，
     *       因此调用方不得盲目重试（重试会在云上再建一批实例）；</li>
     *   <li>提供幂等键时 token 由「幂等键 + 分组身份（凭证/区域/可用区/子网/角色/机型/数量）」派生，
     *       取 SHA-256 十六进制摘要（恰好 64 字符）：同一幂等键的重复请求得到同一个 token，
     *       云厂商据此保证只创建一批实例；不同幂等键必然得到不同 token。</li>
     * </ul>
     * 摘要长度固定为 64 个十六进制字符，因此不需要截断，也就不存在截断导致的碰撞。
     */
    private static String buildGroupClientToken(Long opId,
                                                int groupIdx,
                                                LaunchGroup group,
                                                ResolvedLaunch launch,
                                                String idempotencyKey) {
        if (isBlank(idempotencyKey)) {
            String raw = "cpa-op-" + opId + "-g" + groupIdx + "-" + group.zoneId + "-" + group.placementRole;
            return raw.length() <= 64 ? raw : sha256Hex(raw);
        }
        String material = "cpa-idem|" + idempotencyKey.trim()
                + "|" + launch.credential.getId()
                + "|" + launch.regionId
                + "|" + group.zoneId
                + "|" + group.subnetId
                + "|" + group.placementRole
                + "|" + launch.spec.getInstanceType()
                + "|" + group.vmIds.size();
        return sha256Hex(material);
    }

    private static String sha256Hex(String material) {
        return HmacSigner.sha256Hex(material.getBytes(StandardCharsets.UTF_8));
    }

    private Double computeProjectedMonthlyCost(ResolvedLaunch launch) {
        if (priceTable != null) {
            Double fromTable = priceTable.projectedMonthlyCost(
                    launch.credential.getProviderCode(), launch.regionId,
                    launch.spec.getInstanceType(), launch.slots.size());
            if (fromTable != null) {
                return fromTable;
            }
        }
        return launch.spec.getMonthlyEstimate() != null
                ? Math.round(launch.spec.getMonthlyEstimate() * launch.slots.size() * 100.0) / 100.0
                : null;
    }

    private static String withZone(String zoneId, String message) {
        if (isBlank(zoneId)) {
            return message;
        }
        return "可用区 " + zoneId.trim() + ": " + message;
    }

    /**
     * 请求只指定可用区时，返回该可用区对应的默认子网；无匹配返回 null
     */
    private static String resolveDefaultSubnetForZone(LaunchSettingVO setting,
                                                      String zoneId,
                                                      Map<String, Subnet> subnetsById) {
        if (setting == null || isBlank(setting.getSubnetId())) {
            return null;
        }
        String subnetId = setting.getSubnetId().trim();
        Subnet sub = LaunchRequestValidator.resolveSubnet(subnetsById, subnetId);
        String subnetZone = sub != null ? sub.getZoneId() : setting.getZoneId();
        if (isBlank(subnetZone)) {
            // 区域级子网（如 GCP）不绑定可用区，可用于任意可用区
            return subnetId;
        }
        return zoneId.trim().equals(subnetZone.trim()) ? subnetId : null;
    }

    private Map<String, Subnet> loadSubnetsForVpc(CloudCredential cred, CloudProvider provider, String regionId, String vpcId) {
        if (networkService != null) {
            return networkService.loadSubnetsByVpc(cred, regionId, vpcId);
        }
        Map<String, Subnet> map = new LinkedHashMap<String, Subnet>();
        List<Subnet> live = provider.listSubnets(cred, regionId, vpcId, null);
        if (live != null) {
            for (Subnet s : live) {
                if (s != null && !isBlank(s.getSubnetId())) {
                    map.put(s.getSubnetId(), s);
                }
            }
        }
        return map;
    }

    private static Subnet matchDockerAliasSubnet(Map<String, Subnet> subnetsById, String zoneId) {
        if (subnetsById == null || subnetsById.isEmpty()) {
            return null;
        }
        if (!isBlank(zoneId)) {
            for (Subnet s : subnetsById.values()) {
                if (zoneId.trim().equals(s.getZoneId())) {
                    return s;
                }
            }
            return null;
        }
        return subnetsById.values().iterator().next();
    }

    private static CreateVmRequest copyWithDefaults(CreateVmRequest src, LaunchSettingVO defaults) {
        CreateVmRequest copy = new CreateVmRequest();
        copy.setCredentialId(src.getCredentialId());
        copy.setRegionId(src.getRegionId());
        copy.setVpcId(src.getVpcId());
        copy.setSecurityGroupId(src.getSecurityGroupId());
        copy.setCount(src.getCount());
        copy.setNamePrefix(src.getNamePrefix());
        copy.setChargeType(src.getChargeType());
        copy.setAssignPublicIp(src.getAssignPublicIp());
        copy.setSshMode(src.getSshMode());
        copy.setOsType(src.getOsType());
        copy.setPlacementRole(src.getPlacementRole());
        copy.setAffinityGroup(src.getAffinityGroup());
        copy.setTags(src.getTags());
        copy.setZoneSubnets(src.getZoneSubnets());
        copy.setIdempotencyKey(src.getIdempotencyKey());

        boolean hasExplicitZoneSpec = src.getZonePlan() != null
                || (src.getZoneSubnets() != null && !src.getZoneSubnets().isEmpty())
                || !isBlank(src.getZoneId())
                || !isBlank(src.getSubnetId());

        copy.setZonePlan(src.getZonePlan() != null
                ? src.getZonePlan()
                : (!hasExplicitZoneSpec && defaults != null ? defaults.getZonePlan() : null));
        copy.setZoneId(!isBlank(src.getZoneId())
                ? src.getZoneId()
                : (!hasExplicitZoneSpec && defaults != null ? defaults.getZoneId() : null));
        copy.setSubnetId(!isBlank(src.getSubnetId())
                ? src.getSubnetId()
                : (!hasExplicitZoneSpec && defaults != null ? defaults.getSubnetId() : null));
        // 不将默认 instanceType 预填为显式请求值，保留 null 以便 InstanceSpecSelector 按 roleScope->DEFAULT->YAML->最便宜合规 链降级
        copy.setInstanceType(!isBlank(src.getInstanceType()) ? src.getInstanceType() : null);
        copy.setImageId(!isBlank(src.getImageId())
                ? src.getImageId()
                : (defaults != null ? defaults.getImageId() : null));
        copy.setSystemDiskGb(src.getSystemDiskGb() != null
                ? src.getSystemDiskGb()
                : (defaults != null ? defaults.getSystemDiskGb() : null));
        copy.setDataDiskGb(src.getDataDiskGb() != null
                ? src.getDataDiskGb()
                : (defaults != null ? defaults.getDataDiskGb() : null));
        return copy;
    }

    private void applyProviderInstance(CloudVm vm, VmInstance inst) {
        applyProviderInstance(vm, inst, null);
    }

    private void applyProviderInstance(CloudVm vm, VmInstance inst, String instanceIdToSet) {
        applyProviderInstance(vm, inst, instanceIdToSet, null);
    }

    /**
     * 用云厂商真实状态刷新虚机行
     *
     * @param statusOverride 状态消歧结果（非空时覆盖云厂商原始状态，例如销毁中的实例被报成 STOPPING）
     */
    private void applyProviderInstance(CloudVm vm, VmInstance inst, String instanceIdToSet, String statusOverride) {
        CloudVm patch = new CloudVm();
        patch.setId(vm.getId());
        if (instanceIdToSet != null) {
            patch.setInstanceId(instanceIdToSet);
            vm.setInstanceId(instanceIdToSet);
        }
        String status = statusOverride != null
                ? statusOverride
                : (inst.getStatus() != null ? inst.getStatus().name() : null);
        if (status != null) {
            patch.setStatus(status);
            vm.setStatus(status);
        }
        if (inst.getName() != null) {
            patch.setInstanceName(inst.getName());
            vm.setInstanceName(inst.getName());
        }
        if (inst.getPrivateIp() != null) {
            patch.setPrivateIp(inst.getPrivateIp());
            vm.setPrivateIp(inst.getPrivateIp());
        }
        if (inst.getPublicIp() != null) {
            patch.setPublicIp(inst.getPublicIp());
            vm.setPublicIp(inst.getPublicIp());
        }
        if (inst.getCpu() != null) {
            patch.setCpu(inst.getCpu());
            vm.setCpu(inst.getCpu());
        }
        if (inst.getMemoryGb() != null) {
            patch.setMemoryGb(inst.getMemoryGb());
            vm.setMemoryGb(inst.getMemoryGb());
        }
        if (inst.getDiskGb() != null) {
            patch.setDiskGb(inst.getDiskGb());
            vm.setDiskGb(inst.getDiskGb());
        }
        if (inst.getZoneId() != null) {
            patch.setZoneId(inst.getZoneId());
            vm.setZoneId(inst.getZoneId());
        }
        if (inst.getSubnetId() != null) {
            patch.setSubnetId(inst.getSubnetId());
            vm.setSubnetId(inst.getSubnetId());
        }
        if (inst.getVpcId() != null) {
            patch.setVpcId(inst.getVpcId());
            vm.setVpcId(inst.getVpcId());
        }
        if (inst.getOsType() != null) {
            patch.setOsType(inst.getOsType());
            vm.setOsType(inst.getOsType());
        }
        // 补丁全为空时不能下发 UPDATE（否则 SQL 退化为非法语句）
        if (!hasUpdatableField(patch)) {
            return;
        }
        vmDao.updateSelective(patch);
    }

    private static boolean hasUpdatableField(CloudVm patch) {
        return patch.getInstanceId() != null
                || patch.getInstanceName() != null
                || patch.getStatus() != null
                || patch.getPrivateIp() != null
                || patch.getPublicIp() != null
                || patch.getCpu() != null
                || patch.getMemoryGb() != null
                || patch.getDiskGb() != null
                || patch.getZoneId() != null
                || patch.getSubnetId() != null
                || patch.getVpcId() != null
                || patch.getOsType() != null;
    }

    private static boolean isAdopted(CloudVm vm) {
        return vm.getManaged() != null && vm.getManaged() == 0;
    }

    /**
     * 为云上真实实例匹配创建过程崩溃残留的空 instance_id 行；候选不唯一时不猜测
     */
    private static CloudVm matchOrphanRow(List<CloudVm> orphanRows, VmInstance inst) {
        if (orphanRows == null || orphanRows.isEmpty() || inst == null) {
            return null;
        }
        CloudVm matched = null;
        for (CloudVm row : orphanRows) {
            if (!matchesOrphan(row, inst)) {
                continue;
            }
            if (matched != null) {
                return null;
            }
            matched = row;
        }
        return matched;
    }

    private static boolean matchesOrphan(CloudVm row, VmInstance inst) {
        if (row == null || !isBlank(row.getInstanceId())) {
            return false;
        }
        if (!VmStatus.PENDING.name().equals(row.getStatus())) {
            return false;
        }
        if (isAdopted(row)) {
            return false;
        }
        if (!isBlank(row.getZoneId()) && !isBlank(inst.getZoneId())
                && !row.getZoneId().equals(inst.getZoneId())) {
            return false;
        }
        if (!isBlank(row.getSubnetId()) && !isBlank(inst.getSubnetId())
                && !row.getSubnetId().equals(inst.getSubnetId())) {
            return false;
        }
        if (!isBlank(row.getInstanceType()) && !isBlank(inst.getInstanceType())
                && !row.getInstanceType().equals(inst.getInstanceType())) {
            return false;
        }
        return true;
    }

    private CloudVm requireVm(Long id) {
        CloudVm vm = vmDao.selectById(id);
        if (vm == null) {
            throw new CpaException(ErrorCode.NOT_FOUND, "云主机不存在: " + id);
        }
        return vm;
    }

    private CloudVm requireOperableVm(Long id) {
        CloudVm vm = requireVm(id);
        if (isBlank(vm.getInstanceId())) {
            throw new CpaException(ErrorCode.CONFLICT, "云主机尚未完成创建，暂不允许执行电源操作");
        }
        if (VmStatus.TERMINATED.name().equals(vm.getStatus())) {
            throw new CpaException(ErrorCode.CONFLICT, "云主机已销毁，不允许执行电源操作");
        }
        return vm;
    }

    private String buildCreateResultJson(List<Long> vmIds, List<String> instanceIds) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("vmIds", vmIds);
        result.put("instanceIds", instanceIds);
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    public static VmVO toVo(CloudVm vm) {
        VmVO vo = new VmVO();
        vo.setId(vm.getId());
        vo.setCredentialId(vm.getCredentialId());
        vo.setProviderCode(vm.getProviderCode());
        vo.setRegionId(vm.getRegionId());
        vo.setZoneId(vm.getZoneId());
        vo.setInstanceId(vm.getInstanceId());
        vo.setInstanceName(vm.getInstanceName());
        vo.setInstanceType(vm.getInstanceType());
        vo.setImageId(vm.getImageId());
        vo.setVpcId(vm.getVpcId());
        vo.setSubnetId(vm.getSubnetId());
        vo.setPrivateIp(vm.getPrivateIp());
        vo.setPublicIp(vm.getPublicIp());
        vo.setStatus(vm.getStatus());
        vo.setTargetStatus(vm.getTargetStatus());
        vo.setChargeType(vm.getChargeType());
        vo.setCpu(vm.getCpu());
        vo.setMemoryGb(vm.getMemoryGb());
        vo.setDiskGb(vm.getDiskGb());
        vo.setOsType(vm.getOsType());
        vo.setPlacementRole(vm.getPlacementRole());
        vo.setHostPoolStatus(vm.getHostPoolStatus());
        vo.setManaged(vm.getManaged());
        vo.setCreateTime(vm.getCreateTime());
        vo.setUpdateTime(vm.getUpdateTime());
        return vo;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static final class ResolvedSlot {
        final int slotIndex;
        final String placementRole;
        final int shardIndex;
        final String zoneId;
        final Subnet subnet;

        ResolvedSlot(int slotIndex, String placementRole, int shardIndex, String zoneId, Subnet subnet) {
            this.slotIndex = slotIndex;
            this.placementRole = placementRole;
            this.shardIndex = shardIndex;
            this.zoneId = zoneId;
            this.subnet = subnet;
        }
    }

    private static final class LaunchGroup {
        final String zoneId;
        final String subnetId;
        final String placementRole;
        final List<Long> vmIds = new ArrayList<Long>();

        LaunchGroup(String zoneId, String subnetId, String placementRole) {
            this.zoneId = zoneId;
            this.subnetId = subnetId;
            this.placementRole = placementRole;
        }
    }

    private static final class ResolvedLaunch {
        final CloudCredential credential;
        final CloudProvider provider;
        final String regionId;
        final String vpcId;
        final List<ResolvedSlot> slots;
        final InstanceSpec spec;
        final String resolvedImageId;
        /**
         * 镜像自带的根设备名（AWS 的 RootDeviceName）；镜像未上报时为 null，由云厂商自行解析
         */
        final String rootDeviceName;
        final String chargeType;
        final int systemDiskGb;
        final int dataDiskGb;
        final List<String> warnings;

        ResolvedLaunch(CloudCredential credential,
                       CloudProvider provider,
                       String regionId,
                       String vpcId,
                       List<ResolvedSlot> slots,
                       InstanceSpec spec,
                       String resolvedImageId,
                       String rootDeviceName,
                       String chargeType,
                       int systemDiskGb,
                       int dataDiskGb,
                       List<String> warnings) {
            this.credential = credential;
            this.provider = provider;
            this.regionId = regionId;
            this.vpcId = vpcId;
            this.slots = slots;
            this.spec = spec;
            this.resolvedImageId = resolvedImageId;
            this.rootDeviceName = rootDeviceName;
            this.chargeType = chargeType;
            this.systemDiskGb = systemDiskGb;
            this.dataDiskGb = dataDiskGb;
            this.warnings = warnings == null ? Collections.<String>emptyList() : warnings;
        }
    }
}
