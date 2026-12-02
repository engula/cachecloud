package com.sohu.cache.cloud.vm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.config.VmRules;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.operation.OperationService;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.MetadataService;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.docker.DockerCloudProvider;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.RunVmRequest;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.VmStatus;
import com.sohu.cache.cloud.vm.dao.CloudVmDao;
import com.sohu.cache.cloud.vm.dto.CreateVmRequest;
import com.sohu.cache.cloud.vm.dto.EstimateVmResponse;
import com.sohu.cache.cloud.vm.dto.SyncVmRequest;
import com.sohu.cache.cloud.vm.dto.SyncVmResponse;
import com.sohu.cache.cloud.vm.dto.VmVO;
import com.sohu.cache.cloud.vm.entity.CloudVm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 云主机生命周期服务：创建/估算、查询/刷新、全量同步纳管、开机/关机/重启/销毁与主机池状态回写
 */
@Service
public class VmService {

    private static final Logger log = LoggerFactory.getLogger(VmService.class);
    private static final Set<String> VALID_ROLES = new HashSet<String>(
            Arrays.asList("PRIMARY", "REPLICA", "SENTINEL", "ANY"));
    private static final Set<String> VALID_HOST_POOL_STATUSES = new HashSet<String>(
            Arrays.asList("REGISTERED", "REMOVED"));

    private final CloudVmDao vmDao;
    private final CredentialService credentialService;
    private final CloudProviderRegistry providerRegistry;
    private final MetadataService metadataService;
    private final OperationService operationService;
    private final VmBootstrapService bootstrapService;
    private final VmRules vmRules;
    private final CpaProperties properties;
    private final ObjectMapper objectMapper;

    public VmService(CloudVmDao vmDao,
                     CredentialService credentialService,
                     CloudProviderRegistry providerRegistry,
                     MetadataService metadataService,
                     OperationService operationService,
                     VmBootstrapService bootstrapService,
                     VmRules vmRules,
                     CpaProperties properties) {
        this.vmDao = vmDao;
        this.credentialService = credentialService;
        this.providerRegistry = providerRegistry;
        this.metadataService = metadataService;
        this.operationService = operationService;
        this.bootstrapService = bootstrapService;
        this.vmRules = vmRules;
        this.properties = properties;
        this.objectMapper = new ObjectMapper();
    }

    public EstimateVmResponse estimate(CreateVmRequest req) {
        ResolvedLaunch launch = validateAndResolveLaunch(req, false);
        List<EstimateVmResponse.ZoneAssignment> assignments = new ArrayList<EstimateVmResponse.ZoneAssignment>(launch.count);
        for (int i = 0; i < launch.count; i++) {
            assignments.add(new EstimateVmResponse.ZoneAssignment(
                    i, launch.placementRole, i, launch.subnet.getZoneId(), launch.subnet.getSubnetId()));
        }
        Double monthly = launch.spec.getMonthlyEstimate() != null
                ? launch.spec.getMonthlyEstimate() * launch.count
                : null;
        return new EstimateVmResponse(launch.spec, assignments, monthly);
    }

    public OperationVO create(CreateVmRequest req, String createdBy) {
        ResolvedLaunch launch = validateAndResolveLaunch(req, true);
        SshKeyPairRef keyPair = bootstrapService.ensureSshKeyPair(launch.credential, launch.regionId);
        String sgId = isBlank(req.getSecurityGroupId())
                ? bootstrapService.ensureSecurityGroup(launch.credential, launch.regionId,
                launch.vpcId, launch.subnet.getCidrBlock())
                : req.getSecurityGroupId().trim();
        String safeRequestJson = bootstrapService.buildSafeRequestJson(
                req, launch.spec, launch.regionId, launch.vpcId, launch.subnet.getZoneId(), launch.subnet.getSubnetId());
        String extraJson = bootstrapService.buildVmExtraJson(keyPair, sgId);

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
                    List<Long> vmIds = new ArrayList<Long>(launch.count);
                    for (int i = 0; i < launch.count; i++) {
                        CloudVm vm = new CloudVm();
                        vm.setCredentialId(launch.credential.getId());
                        vm.setProviderCode(launch.credential.getProviderCode());
                        vm.setRegionId(launch.regionId);
                        vm.setZoneId(launch.subnet.getZoneId());
                        vm.setInstanceId(null);
                        vm.setCreateOperationId(op.getId());
                        vm.setInstanceName(namePrefix + (i + 1));
                        vm.setInstanceType(launch.spec.getInstanceType());
                        vm.setImageId(req.getImageId().trim());
                        vm.setVpcId(launch.vpcId);
                        vm.setSubnetId(launch.subnet.getSubnetId());
                        vm.setStatus(VmStatus.PENDING.name());
                        vm.setTargetStatus(VmStatus.RUNNING.name());
                        vm.setChargeType(launch.chargeType);
                        vm.setCpu(launch.spec.getCpu());
                        vm.setMemoryGb(launch.spec.getMemoryGb());
                        vm.setDiskGb(totalDiskGb);
                        vm.setOsType(req.getOsType());
                        vm.setPlacementRole(launch.placementRole);
                        vm.setHostPoolStatus("NOT_REGISTERED");
                        vm.setManaged(1);
                        vm.setExtraJson(extraJson);
                        vmDao.insert(vm);
                        vmIds.add(vm.getId());
                    }

                    RunVmRequest runReq = new RunVmRequest();
                    runReq.setRegionId(launch.regionId);
                    runReq.setZoneId(launch.subnet.getZoneId());
                    runReq.setInstanceType(launch.spec.getInstanceType());
                    runReq.setImageId(req.getImageId().trim());
                    runReq.setVpcId(launch.vpcId);
                    runReq.setSubnetId(launch.subnet.getSubnetId());
                    runReq.setSecurityGroupId(sgId);
                    runReq.setCount(launch.count);
                    runReq.setNamePrefix(namePrefix);
                    runReq.setSystemDiskGb(launch.systemDiskGb);
                    runReq.setDataDiskGb(launch.dataDiskGb);
                    runReq.setAssignPublicIp(Boolean.TRUE.equals(req.getAssignPublicIp()));
                    runReq.setSshKeyPairName(keyPair != null ? keyPair.getName() : null);
                    runReq.setChargeType(launch.chargeType);
                    runReq.setPlacementRole(launch.placementRole);
                    runReq.setAffinityGroup(req.getAffinityGroup());
                    runReq.setOsType(req.getOsType());
                    runReq.setVmIds(vmIds);
                    runReq.setTags(req.getTags());

                    String clientToken = "cpa-op-" + op.getId() + "-" + launch.subnet.getZoneId() + "-" + launch.placementRole;
                    List<String> instanceIds;
                    try {
                        instanceIds = launch.provider.runInstances(launch.credential, runReq, clientToken);
                    } catch (RuntimeException ex) {
                        vmDao.deleteByIds(vmIds);
                        throw ex;
                    }

                    int returned = instanceIds == null ? 0 : instanceIds.size();
                    if (returned != vmIds.size()) {
                        int keptCount = Math.min(returned, vmIds.size());
                        List<Long> keptVmIds = new ArrayList<Long>(keptCount);
                        List<String> keptInstanceIds = new ArrayList<String>(keptCount);
                        for (int i = 0; i < keptCount; i++) {
                            CloudVm patch = new CloudVm();
                            patch.setId(vmIds.get(i));
                            patch.setInstanceId(instanceIds.get(i));
                            vmDao.updateSelective(patch);
                            keptVmIds.add(vmIds.get(i));
                            keptInstanceIds.add(instanceIds.get(i));
                        }
                        if (!keptVmIds.isEmpty()) {
                            vmDao.clearTargetStatusByIds(keptVmIds);
                        }
                        if (keptCount < vmIds.size()) {
                            List<Long> unbacked = new ArrayList<Long>(vmIds.subList(keptCount, vmIds.size()));
                            vmDao.deleteByIds(unbacked);
                        }
                        String partialJson = keptVmIds.isEmpty() ? null : buildCreateResultJson(keptVmIds, keptInstanceIds);
                        ProviderException mismatch = new ProviderException(launch.credential.getProviderCode(),
                                "InstanceCountMismatch",
                                "云厂商返回实例数量不匹配: 期望 " + vmIds.size() + "，实际 " + returned);
                        throw OperationService.partialFailure(mismatch, partialJson);
                    }

                    for (int i = 0; i < vmIds.size(); i++) {
                        CloudVm patch = new CloudVm();
                        patch.setId(vmIds.get(i));
                        patch.setInstanceId(instanceIds.get(i));
                        vmDao.updateSelective(patch);
                    }

                    String singleResourceId = vmIds.size() == 1 ? instanceIds.get(0) : null;
                    String resultJson = buildCreateResultJson(vmIds, instanceIds);
                    return OperationService.SyncOutcome.batch(singleResourceId, vmIds, resultJson);
                }
        );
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
                applyProviderInstance(vm, inst);
            } else if (VmStatus.TERMINATING.name().equals(vm.getStatus())) {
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
        if (existingRows != null) {
            for (CloudVm row : existingRows) {
                if (!isBlank(req.getVpcId()) && !req.getVpcId().trim().equals(row.getVpcId())) {
                    continue;
                }
                if (!isBlank(row.getInstanceId())) {
                    existingByInstanceId.put(row.getInstanceId(), row);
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
                    provider.deleteInstance(cred, vm.getRegionId(), vm.getInstanceId());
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

    private ResolvedLaunch validateAndResolveLaunch(CreateVmRequest req, boolean requireImage) {
        List<String> errors = new ArrayList<String>();
        int count = req.getCount() == null ? 1 : req.getCount();
        if (count < 1 || count > 10) {
            errors.add("count 必须在 1 到 10 之间");
        }
        String chargeType = isBlank(req.getChargeType()) ? "PostPaid" : req.getChargeType().trim();
        if (!"PostPaid".equals(chargeType)) {
            errors.add("当前仅支持按量付费 PostPaid，不支持 " + chargeType);
        }
        String role = isBlank(req.getPlacementRole()) ? "ANY" : req.getPlacementRole().trim();
        if (!VALID_ROLES.contains(role)) {
            errors.add("placementRole 不合法: " + role);
        }
        if (requireImage && isBlank(req.getImageId())) {
            errors.add("imageId 不能为空");
        }
        int systemDiskGb = req.getSystemDiskGb() == null
                ? properties.getDocker().getDiskGb()
                : req.getSystemDiskGb();
        int dataDiskGb = req.getDataDiskGb() == null ? 0 : req.getDataDiskGb();
        if (systemDiskGb < vmRules.getMinDiskGb() || systemDiskGb > vmRules.getMaxDiskGb()) {
            errors.add("systemDiskGb 必须在 " + vmRules.getMinDiskGb() + " 到 " + vmRules.getMaxDiskGb() + " 之间");
        }
        if (dataDiskGb < 0 || dataDiskGb > vmRules.getMaxDiskGb()) {
            errors.add("dataDiskGb 必须在 0 到 " + vmRules.getMaxDiskGb() + " 之间");
        }
        if (!errors.isEmpty()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, String.join("; ", errors));
        }

        CloudCredential cred = credentialService.loadDto(req.getCredentialId());
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());

        String regionId = req.getRegionId().trim();
        String vpcId = req.getVpcId().trim();

        // 实时校验子网归属 VPC
        List<Subnet> vpcSubnets = provider.listSubnets(cred, regionId, vpcId, null);
        Subnet matchedSubnet = matchSubnet(cred.getProviderCode(), vpcSubnets, req.getSubnetId(), req.getZoneId());
        if (matchedSubnet == null) {
            throw new CpaException(ErrorCode.INVALID_PARAM,
                    "子网不属于指定 VPC 或不存在: vpcId=" + vpcId + ", subnetId=" + req.getSubnetId());
        }

        // 按目录与 VmRules 校验或选择实例规格
        List<InstanceSpec> catalog = metadataService.listInstanceSpecs(
                cred.getId(), regionId, matchedSubnet.getZoneId());
        InstanceSpec spec = resolveSpec(cred.getProviderCode(), catalog, req.getInstanceType());

        return new ResolvedLaunch(cred, provider, regionId, vpcId, matchedSubnet, spec, count, chargeType, role, systemDiskGb, dataDiskGb);
    }

    private Subnet matchSubnet(String providerCode, List<Subnet> vpcSubnets, String subnetId, String zoneId) {
        if (vpcSubnets == null || vpcSubnets.isEmpty()) {
            return null;
        }
        String trimmedSub = subnetId == null ? "" : subnetId.trim();
        String trimmedZone = zoneId == null ? "" : zoneId.trim();

        // Docker 模式下支持 subnet-devnet 别名映射到指定可用区（或首个可用区）子网
        if (DockerCloudProvider.CODE.equals(providerCode) && "subnet-devnet".equals(trimmedSub)) {
            if (!trimmedZone.isEmpty()) {
                for (Subnet s : vpcSubnets) {
                    if (trimmedZone.equals(s.getZoneId())) {
                        return s;
                    }
                }
                return null;
            }
            return vpcSubnets.get(0);
        }

        if (trimmedSub.isEmpty()) {
            return null;
        }
        for (Subnet s : vpcSubnets) {
            if (trimmedSub.equals(s.getSubnetId())) {
                if (!trimmedZone.isEmpty() && !trimmedZone.equals(s.getZoneId())) {
                    return null;
                }
                return s;
            }
        }
        return null;
    }

    private InstanceSpec resolveSpec(String providerCode, List<InstanceSpec> catalog, String requestedType) {
        if (catalog == null || catalog.isEmpty()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "目标可用区无可查询实例规格");
        }
        if (!isBlank(requestedType)) {
            String target = requestedType.trim();
            for (InstanceSpec s : catalog) {
                if (target.equals(s.getInstanceType())) {
                    if (!s.isEligible()) {
                        throw new CpaException(ErrorCode.INVALID_PARAM,
                                "实例规格不符合准入规则(" + s.getIneligibleReason() + "): " + target);
                    }
                    return s;
                }
            }
            throw new CpaException(ErrorCode.INVALID_PARAM, "实例规格不存在: " + target);
        }

        String defaultType = vmRules.defaultInstanceType(providerCode);
        if (!isBlank(defaultType)) {
            for (InstanceSpec s : catalog) {
                if (defaultType.equals(s.getInstanceType()) && s.isEligible()) {
                    return s;
                }
            }
        }
        for (InstanceSpec s : catalog) {
            if (s.isEligible()) {
                return s;
            }
        }
        throw new CpaException(ErrorCode.INVALID_PARAM, "目标可用区无满足准入规则的实例规格");
    }

    private void applyProviderInstance(CloudVm vm, VmInstance inst) {
        CloudVm patch = new CloudVm();
        patch.setId(vm.getId());
        if (inst.getStatus() != null) {
            patch.setStatus(inst.getStatus().name());
            vm.setStatus(inst.getStatus().name());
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
        vmDao.updateSelective(patch);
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

    private static final class ResolvedLaunch {
        final CloudCredential credential;
        final CloudProvider provider;
        final String regionId;
        final String vpcId;
        final Subnet subnet;
        final InstanceSpec spec;
        final int count;
        final String chargeType;
        final String placementRole;
        final int systemDiskGb;
        final int dataDiskGb;

        ResolvedLaunch(CloudCredential credential,
                       CloudProvider provider,
                       String regionId,
                       String vpcId,
                       Subnet subnet,
                       InstanceSpec spec,
                       int count,
                       String chargeType,
                       String placementRole,
                       int systemDiskGb,
                       int dataDiskGb) {
            this.credential = credential;
            this.provider = provider;
            this.regionId = regionId;
            this.vpcId = vpcId;
            this.subnet = subnet;
            this.spec = spec;
            this.count = count;
            this.chargeType = chargeType;
            this.placementRole = placementRole;
            this.systemDiskGb = systemDiskGb;
            this.dataDiskGb = dataDiskGb;
        }
    }
}
