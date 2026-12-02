package com.sohu.cache.web.service.impl;

import com.sohu.cache.configuration.CloudAdaptorProperties;
import com.sohu.cache.constant.MachineInfoEnum;
import com.sohu.cache.dao.MachineRoomDao;
import com.sohu.cache.entity.InstanceInfo;
import com.sohu.cache.entity.MachineInfo;
import com.sohu.cache.entity.MachineMemStatInfo;
import com.sohu.cache.entity.MachineRoom;
import com.sohu.cache.exception.CloudAdaptorException;
import com.sohu.cache.machine.MachineCenter;
import com.sohu.cache.machine.MachineDeployCenter;
import com.sohu.cache.ssh.SSHService;
import com.sohu.cache.ssh.SSHTemplate;
import com.sohu.cache.task.TaskService;
import com.sohu.cache.util.ConstUtils;
import com.sohu.cache.web.service.CloudVmService;
import com.sohu.cache.web.vo.cloud.CloudCredentialVO;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanRequest;
import com.sohu.cache.web.vo.cloud.CloudDeployPlanVO;
import com.sohu.cache.web.vo.cloud.CloudImageVO;
import com.sohu.cache.web.vo.cloud.CloudInstanceSpecVO;
import com.sohu.cache.web.vo.cloud.CloudOperationVO;
import com.sohu.cache.web.vo.cloud.CloudPageResult;
import com.sohu.cache.web.vo.cloud.CloudProviderVO;
import com.sohu.cache.web.vo.cloud.CloudRegionVO;
import com.sohu.cache.web.vo.cloud.CloudSubnetVO;
import com.sohu.cache.web.vo.cloud.CloudVmRowVO;
import com.sohu.cache.web.vo.cloud.CloudVmVO;
import com.sohu.cache.web.vo.cloud.CloudVpcVO;
import com.sohu.cache.web.vo.cloud.CloudZoneVO;
import com.sohu.cache.web.vo.cloud.CreateCloudVmRequest;
import com.sohu.cache.web.vo.cloud.CreateVmResult;
import com.sohu.cache.web.vo.cloud.EstimateVmResult;
import com.sohu.cache.web.vo.cloud.LaunchSettingVO;
import com.sohu.cache.web.vo.cloud.LaunchSettingsBundleVO;
import com.sohu.cache.web.vo.cloud.ProvisionPreview;
import com.sohu.cache.web.vo.cloud.SaveLaunchSettingRequest;
import org.apache.commons.lang.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * CloudVmService 实现：负责云主机与 CacheCloud 主机池之间的映射、同 VPC 预检、SSH 校验与状态回写
 */
@Service("cloudVmService")
public class CloudVmServiceImpl implements CloudVmService {

    private static final Logger logger = LoggerFactory.getLogger(CloudVmServiceImpl.class);
    private static final int ROOM_NAME_MAX_LEN = 20;
    private static final int IP_NETWORK_MAX_LEN = 32;
    private static final int EXTRA_DESC_MAX_LEN = 255;
    private static final int SSH_CHECK_ATTEMPTS = 3;

    private final CloudProviderAdaptorClient client;
    private final MachineCenter machineCenter;
    private final MachineDeployCenter machineDeployCenter;
    private final MachineRoomDao machineRoomDao;
    private final SSHService sshService;
    private final TaskService taskService;
    private final CloudAdaptorProperties properties;
    private final CloudZonePlacementPlanner placementPlanner;

    private long sshRetryDelayMs = 5000L;

    @Autowired
    public CloudVmServiceImpl(CloudProviderAdaptorClient client,
                              MachineCenter machineCenter,
                              MachineDeployCenter machineDeployCenter,
                              MachineRoomDao machineRoomDao,
                              SSHService sshService,
                              TaskService taskService,
                              CloudAdaptorProperties properties,
                              CloudZonePlacementPlanner placementPlanner) {
        this.client = client;
        this.machineCenter = machineCenter;
        this.machineDeployCenter = machineDeployCenter;
        this.machineRoomDao = machineRoomDao;
        this.sshService = sshService;
        this.taskService = taskService;
        this.properties = properties;
        this.placementPlanner = placementPlanner;
    }

    void setSshRetryDelayMs(long sshRetryDelayMs) {
        this.sshRetryDelayMs = Math.max(0L, sshRetryDelayMs);
    }

    @Override
    public List<CloudProviderVO> listProviders() {
        return client.listProviders();
    }

    @Override
    public List<CloudCredentialVO> listCredentials(String providerCode) {
        CloudPageResult<CloudCredentialVO> page = client.listCredentials(providerCode, null, 1, 200);
        return (page == null || page.getItems() == null)
                ? Collections.<CloudCredentialVO>emptyList()
                : page.getItems();
    }

    @Override
    public List<CloudRegionVO> listRegions(Long credentialId) {
        return client.listRegions(credentialId);
    }

    @Override
    public List<CloudZoneVO> listZones(Long credentialId, String regionId) {
        return client.listZones(credentialId, regionId);
    }

    @Override
    public List<CloudInstanceSpecVO> listInstanceSpecs(Long credentialId, String regionId, String zoneId) {
        return client.listInstanceSpecs(credentialId, regionId, zoneId);
    }

    @Override
    public List<CloudImageVO> listImages(Long credentialId, String regionId, String osType) {
        return client.listImages(credentialId, regionId, osType);
    }

    @Override
    public LaunchSettingsBundleVO getLaunchSettings(Long credentialId, String regionId, String roleScope) {
        return client.getLaunchSettings(credentialId, regionId, roleScope);
    }

    @Override
    public LaunchSettingVO saveLaunchSettings(SaveLaunchSettingRequest req) {
        return client.saveLaunchSettings(req);
    }

    @Override
    public CloudPageResult<CloudVpcVO> listVpcs(Long credentialId, String regionId, String vpcId, int page, int size) {
        return client.listVpcs(credentialId, regionId, vpcId, page, size);
    }

    @Override
    public CloudPageResult<CloudSubnetVO> listSubnets(Long credentialId, String regionId, String vpcId, String zoneId, int page, int size) {
        return client.listSubnets(credentialId, regionId, vpcId, zoneId, page, size);
    }

    @Override
    public ProvisionPreview preview(CreateCloudVmRequest req) {
        return evaluatePreview(req, false);
    }

    private ProvisionPreview evaluatePreview(CreateCloudVmRequest req, boolean failFast) {
        ProvisionPreview preview = new ProvisionPreview();
        if (req == null) {
            if (failFast) {
                throw new CloudAdaptorException(400, "INVALID_PARAM", "请求参数不能为空");
            }
            preview.getProblems().add("请求参数不能为空");
            return preview;
        }

        // 1. 客户端侧同 VPC 预检（integration §3.5）
        String vpcError = checkHomeVpc(req.getVpcId(), req.getRegionId());
        if (vpcError != null) {
            if (failFast) {
                Map<String, Object> data = new LinkedHashMap<String, Object>();
                data.put("homeVpcId", properties.getHomeVpcId());
                data.put("homeRegionId", properties.getHomeRegionId());
                data.put("targetVpcId", req.getVpcId());
                data.put("targetRegionId", req.getRegionId());
                throw new CloudAdaptorException(409, "VPC_MISMATCH", vpcError, data);
            }
            preview.getProblems().add(vpcError);
            return preview;
        }

        // 2. 先读取适配器运行期保存的 launch-settings（最优匹配 DATA/SENTINEL/DEFAULT），再按 YAML 兜底补齐缺失项
        String providerCode = null;
        if (req.getCredentialId() != null) {
            try {
                CloudCredentialVO cred = client.getCredential(req.getCredentialId());
                if (cred != null) {
                    providerCode = cred.getProviderCode();
                }
            } catch (CloudAdaptorException ex) {
                if (failFast) {
                    throw ex;
                }
                preview.getProblems().add(ex.getMessage());
                return preview;
            }
            if (StringUtils.isNotBlank(req.getRegionId())) {
                applySavedLaunchSettings(req);
            }
        }
        applyLaunchDefaults(req, providerCode);

        // 3. 调用适配器 /v1/vms/estimate 作为权威校验与估算
        try {
            EstimateVmResult est = client.estimate(req);
            if (est != null) {
                preview.setSpec(est.getSpec());
                preview.setProjectedMonthlyCost(est.getProjectedMonthlyCost());
                if (est.getZoneAssignments() != null) {
                    preview.setZoneAssignments(est.getZoneAssignments());
                }
            }
            preview.setImage(req.getImageId());
            String resolvedZone = req.getZoneId();
            String resolvedSubnet = req.getSubnetId();
            if (!preview.getZoneAssignments().isEmpty()) {
                resolvedZone = preview.getZoneAssignments().get(0).getZoneId();
                resolvedSubnet = preview.getZoneAssignments().get(0).getSubnetId();
            }
            preview.setSubnet(resolvedSubnet);
            preview.setRoomName(computeRoomName(providerCode, req.getRegionId(), resolvedZone));
        } catch (CloudAdaptorException ex) {
            if (failFast) {
                throw ex;
            }
            preview.getProblems().add(ex.getMessage());
        }
        return preview;
    }

    @Override
    public CreateVmResult provision(CreateCloudVmRequest req) {
        evaluatePreview(req, true);
        return client.createVm(req);
    }

    @Override
    public CloudDeployPlanVO planDeploy(CloudDeployPlanRequest req) {
        if (req == null) {
            throw new CloudAdaptorException(400, "INVALID_PARAM", "部署编排请求不能为空");
        }
        // 哨兵拓扑且需要分配哨兵节点时，不在 SQL 层按数据节点 useType 过滤，以免筛掉 use_type=3 的哨兵宿主机；
        // 数据节点的 useType 过滤由 CloudZonePlacementPlanner 统一执行
        boolean needsSentinelHosts = "SENTINEL".equalsIgnoreCase(req.getTopology())
                && req.getSentinelZoneIds() != null && !req.getSentinelZoneIds().isEmpty();
        Integer queryUseType = needsSentinelHosts ? null : req.getUseType();
        List<MachineMemStatInfo> stats = machineCenter.getMachineInfoAndUsedInfo(
                null, MachineInfoEnum.TypeEnum.REDIS_NODE.getType(), queryUseType, null, null);
        List<CloudZonePlacementPlanner.CandidateHost> candidates = new ArrayList<CloudZonePlacementPlanner.CandidateHost>();
        if (stats != null) {
            for (MachineMemStatInfo st : stats) {
                if (st == null || StringUtils.isBlank(st.getIp())) {
                    continue;
                }
                MachineInfo mi = machineCenter.getMachineInfoByIp(st.getIp());
                String role = mi != null ? CloudZonePlacementPlanner.extractRole(mi.getExtraDesc()) : "ANY";
                long freeMemMb = Math.min(st.getFreeMem(), st.getFreeApplyMem());
                int freeCpu = Math.max(0, st.getCpu() - st.getInstanceNum());
                candidates.add(new CloudZonePlacementPlanner.CandidateHost(
                        st.getIp(), st.getRack(), role, freeMemMb, freeCpu, st.getUseType()));
            }
        }
        return placementPlanner.plan(req, candidates);
    }

    @Override
    public CloudPageResult<CloudVmRowVO> listVms(Long credentialId,
                                                 String regionId,
                                                 String zoneId,
                                                 String placementRole,
                                                 String status,
                                                 String ip,
                                                 int page,
                                                 int size,
                                                 boolean sync) {
        if (sync && credentialId != null && StringUtils.isNotBlank(regionId)) {
            client.syncVms(credentialId, regionId);
        }
        CloudPageResult<CloudVmVO> vmPage = client.listVms(
                credentialId, regionId, zoneId, placementRole, status, ip, null, page, size);
        if (vmPage == null || vmPage.getItems() == null) {
            return new CloudPageResult<CloudVmRowVO>(0L, page, size, Collections.<CloudVmRowVO>emptyList());
        }

        Map<String, Integer> instanceCounts = machineCenter.getMachineInstanceCountMap();
        List<CloudVmRowVO> rows = new ArrayList<CloudVmRowVO>(vmPage.getItems().size());
        for (CloudVmVO vm : vmPage.getItems()) {
            CloudVmRowVO row = new CloudVmRowVO();
            row.setVm(vm);
            row.setPlacementRole(vm.getPlacementRole());
            if (StringUtils.isNotBlank(vm.getPrivateIp())) {
                MachineInfo mi = machineCenter.getMachineInfoByIp(vm.getPrivateIp());
                if (mi != null) {
                    row.setMachineId(mi.getId());
                    row.setAvailable(mi.getAvailable());
                    row.setRoomName(mi.getRoom());
                    row.setRegistered(!mi.isOffline());
                }
                if (instanceCounts != null && instanceCounts.containsKey(vm.getPrivateIp())) {
                    row.setInstanceCount(instanceCounts.get(vm.getPrivateIp()));
                }
            }
            rows.add(row);
        }
        return new CloudPageResult<CloudVmRowVO>(vmPage.getTotal(), vmPage.getPage(), vmPage.getSize(), rows);
    }

    @Override
    public CloudVmVO getVm(Long vmId, boolean refresh) {
        return client.getVm(vmId, refresh);
    }

    @Override
    public CloudOperationVO getOperation(Long operationId, int waitSeconds) {
        return client.getOperation(operationId, waitSeconds);
    }

    @Override
    public List<CloudOperationVO> waitOperations(List<Long> operationIds, int waitSeconds, String waitFor) {
        return client.waitOperations(operationIds, waitSeconds, waitFor);
    }

    @Override
    public CloudOperationVO deleteVm(Long vmId, boolean force) {
        return client.deleteVm(vmId, force);
    }

    @Override
    public CloudVmVO registerToHostPool(Long vmId, Integer useType) {
        // 1. 拉取云主机实时状态，校验 RUNNING 且有内网 IP
        CloudVmVO vm = client.getVm(vmId, true);
        if (vm == null || !"RUNNING".equals(vm.getStatus()) || StringUtils.isBlank(vm.getPrivateIp())) {
            throw new CloudAdaptorException(409, "CONFLICT", "虚机未就绪（非 RUNNING 状态或尚无内网 IP）");
        }

        // 2. 检查内网 IP 是否已被其他在线机器占用（允许幂等重注册或重新启用已下线行；严格按词边界匹配 vmId 避免前缀误判）
        MachineInfo existing = machineCenter.getMachineInfoByIp(vm.getPrivateIp());
        if (existing != null && !existing.isOffline()) {
            String desc = existing.getExtraDesc();
            if (!matchesVmId(desc, vmId)) {
                throw new CloudAdaptorException(409, "CONFLICT",
                        "IP " + vm.getPrivateIp() + " 已被其他在线机器占用，拒绝覆盖注册");
            }
        }

        // 3. 使用 CacheCloud 全局 SSH 身份验证真实登录（最多 3 次）
        if (!verifySshLogin(vm.getPrivateIp())) {
            throw new CloudAdaptorException(409, "CONFLICT",
                    "SSH登录失败(" + vm.getPrivateIp() + "), 请检查cachecloud机器ssh配置与adaptor bootstrap配置是否一致");
        }

        // 4. 确保机房存在
        MachineRoom room = ensureRoom(vm, null);

        // 5. 写入主机池 machine_info（优先入池，确保机器立即可用）
        int resolvedUseType = useType != null ? useType : properties.getDefaultUseType();
        MachineInfo machineInfo = toMachineInfo(vm, room.getName(), resolvedUseType);
        boolean added = machineDeployCenter.addMachine(machineInfo);
        if (!added) {
            throw new CloudAdaptorException(500, "REGISTER_FAILED", "写入 CacheCloud 主机池失败: ip=" + vm.getPrivateIp());
        }

        // 6. 回写适配器 host_pool_status=REGISTERED（回写失败记录告警但机器已入池）
        try {
            CloudVmVO updated = client.updateHostPool(vmId, "REGISTERED");
            return updated != null ? updated : vm;
        } catch (Exception ex) {
            logger.warn("主机已写入 machine_info(ip={})，但回写适配器 REGISTERED 状态失败(vmId={}): {}",
                    vm.getPrivateIp(), vmId, ex.getMessage());
            vm.setHostPoolStatus("REGISTERED");
            return vm;
        }
    }

    @Override
    public void unregisterFromHostPool(Long vmId) {
        CloudVmVO vm = client.getVm(vmId, false);
        if (vm == null) {
            return;
        }
        if (StringUtils.isNotBlank(vm.getPrivateIp())) {
            MachineInfo info = machineCenter.getMachineInfoByIp(vm.getPrivateIp());
            if (info != null) {
                List<InstanceInfo> instances = machineCenter.getMachineInstanceInfo(vm.getPrivateIp());
                if (instances != null && !instances.isEmpty()) {
                    throw new CloudAdaptorException(409, "CONFLICT",
                            "机器 " + vm.getPrivateIp() + " 下仍有 " + instances.size() + " 个实例, 请先下线实例");
                }
                machineDeployCenter.removeMachine(info);
            }
        }
        try {
            client.updateHostPool(vmId, "REMOVED");
        } catch (Exception ex) {
            logger.warn("已从主机池移除云主机(vmId={})，但回写适配器 REMOVED 状态失败: {}", vmId, ex.getMessage());
        }
    }

    @Override
    public MachineRoom ensureRoom(CloudVmVO vm, CloudSubnetVO subnet) {
        String roomName = computeRoomName(vm.getProviderCode(), vm.getRegionId(), vm.getZoneId());
        List<MachineRoom> rooms = machineRoomDao.getEffectiveRoom();
        if (rooms != null) {
            for (MachineRoom r : rooms) {
                if (roomName.equals(r.getName())) {
                    return r;
                }
            }
        }
        String ipNetwork = (subnet != null && StringUtils.isNotBlank(subnet.getCidrBlock()))
                ? truncate(subnet.getCidrBlock(), IP_NETWORK_MAX_LEN)
                : "";
        String desc = "auto-created by cloud-provider-adaptor ("
                + safe(vm.getProviderCode()) + " " + safe(vm.getRegionId())
                + ("region".equalsIgnoreCase(properties.getRoomLevel()) ? "" : " " + safe(vm.getZoneId()))
                + ")";
        MachineRoom created = new MachineRoom(roomName, 1, desc, ipNetwork, resolveOperator(vm.getProviderCode()));
        machineDeployCenter.addMachineRoom(created);
        return created;
    }

    @Override
    public MachineInfo toMachineInfo(CloudVmVO vm, String roomName, int useType) {
        Date now = new Date();
        MachineInfo info = new MachineInfo();
        info.setIp(vm.getPrivateIp());
        info.setRoom(truncate(roomName, ROOM_NAME_MAX_LEN));
        info.setMem(vm.getMemoryGb() == null ? 0 : vm.getMemoryGb());
        info.setCpu(vm.getCpu() == null ? 0 : vm.getCpu());
        info.setDisk(vm.getDiskGb() == null ? 0 : vm.getDiskGb());
        info.setVirtual(1);
        info.setRealIp("");
        info.setType(MachineInfoEnum.TypeEnum.REDIS_NODE.getType());
        info.setUseType(useType);
        info.setDisType(mapDisType(vm.getOsType()));
        info.setK8sType(0);
        info.setRack(vm.getZoneId());
        int groupId = (vm.getId() != null && vm.getId() > 0 && vm.getId() <= Integer.MAX_VALUE)
                ? vm.getId().intValue()
                : 0;
        info.setGroupId(groupId);
        String role = StringUtils.isBlank(vm.getPlacementRole()) ? "ANY" : vm.getPlacementRole();
        String extraDesc = "cloud-provider-adaptor vmId=" + vm.getId()
                + " provider=" + safe(vm.getProviderCode())
                + " region=" + safe(vm.getRegionId())
                + " zone=" + safe(vm.getZoneId())
                + " role=" + role
                + " instanceId=" + safe(vm.getInstanceId());
        info.setExtraDesc(truncate(extraDesc, EXTRA_DESC_MAX_LEN));
        info.setSshUser(ConstUtils.USERNAME);
        info.setSshPasswd(ConstUtils.PASSWORD);
        info.setServiceTime(now);
        info.setModifyTime(now);
        info.setFaultCount(0);
        info.setWarn(1);
        info.setCollect(1);
        info.setAvailable(MachineInfoEnum.AvailableEnum.YES.getValue());
        info.setVersionInstall(null);
        return info;
    }

    @Override
    public void notifyMachineRemoved(String ip) {
        if (StringUtils.isBlank(ip)) {
            return;
        }
        try {
            CloudVmVO vm = client.getVmByIp(ip.trim());
            if (vm != null && "REGISTERED".equals(vm.getHostPoolStatus())) {
                client.updateHostPool(vm.getId(), "REMOVED");
                logger.info("已同步主机下线状态至云适配器: ip={}, vmId={}, hostPoolStatus=REMOVED", ip, vm.getId());
            }
        } catch (Exception ex) {
            logger.debug("通知云适配器主机下线跳过/失败(不影响原删除流程): ip={}, reason={}", ip, ex.getMessage());
        }
    }

    @Override
    public long submitProvisionTask(CreateCloudVmRequest req, String userName) {
        evaluatePreview(req, true);
        return taskService.addCloudVmProvisionTask(req, userName, -1L);
    }

    @Override
    public long submitReleaseTask(List<Long> vmIds, boolean force, String userName) {
        if (vmIds == null || vmIds.isEmpty()) {
            throw new CloudAdaptorException(400, "INVALID_PARAM", "vmIds 不能为空");
        }
        return taskService.addCloudVmReleaseTask(vmIds, force, userName, -1L);
    }

    private String checkHomeVpc(String targetVpcId, String targetRegionId) {
        String homeVpc = properties.getHomeVpcId();
        if (StringUtils.isBlank(homeVpc)) {
            return null;
        }
        String trimmedVpc = targetVpcId == null ? "" : targetVpcId.trim();
        boolean vpcAllowed = homeVpc.trim().equals(trimmedVpc)
                || (properties.getAllowedVpcIds() != null && properties.getAllowedVpcIds().contains(trimmedVpc));
        String homeRegion = properties.getHomeRegionId();
        boolean regionAllowed = StringUtils.isBlank(homeRegion)
                || (targetRegionId != null && homeRegion.trim().equals(targetRegionId.trim()));
        if (!vpcAllowed || !regionAllowed) {
            return "目标VPC " + trimmedVpc + "(region " + safe(targetRegionId)
                    + ") 不是CacheCloud所在VPC " + homeVpc + "(" + safe(homeRegion)
                    + "), 无法访问其中主机; 如已配置VPC对等连接请加入 cachecloud.cloud.adaptor.allowed-vpc-ids";
        }
        return null;
    }

    private void applySavedLaunchSettings(CreateCloudVmRequest req) {
        try {
            String roleScope = resolveRoleScope(req);
            LaunchSettingsBundleVO bundle = client.getLaunchSettings(req.getCredentialId(), req.getRegionId(), roleScope);
            LaunchSettingVO eff = bundle == null ? null : bundle.getEffective();
            if (eff == null) {
                return;
            }
            if (StringUtils.isBlank(req.getInstanceType()) && StringUtils.isNotBlank(eff.getInstanceType())) {
                req.setInstanceType(eff.getInstanceType());
            }
            if (StringUtils.isBlank(req.getImageId()) && StringUtils.isNotBlank(eff.getImageId())) {
                req.setImageId(eff.getImageId());
            }
            boolean hasMultiZonePlan = req.getZonePlan() != null
                    || (req.getZoneSubnets() != null && !req.getZoneSubnets().isEmpty());
            boolean hasExplicitZoneSpec = hasMultiZonePlan
                    || StringUtils.isNotBlank(req.getZoneId())
                    || StringUtils.isNotBlank(req.getSubnetId());
            if (!hasExplicitZoneSpec) {
                if (eff.getZonePlan() != null) {
                    req.setZonePlan(eff.getZonePlan());
                } else {
                    if (StringUtils.isNotBlank(eff.getZoneId())) {
                        req.setZoneId(eff.getZoneId());
                    }
                    if (StringUtils.isNotBlank(eff.getSubnetId())) {
                        req.setSubnetId(eff.getSubnetId());
                    }
                }
            } else if (!hasMultiZonePlan && StringUtils.isBlank(req.getSubnetId()) && StringUtils.isNotBlank(eff.getSubnetId())) {
                // 仅当未指定 zoneId 或与默认 zoneId 一致时才补齐默认 subnetId，避免跨区子网错配
                if (StringUtils.isBlank(req.getZoneId())
                        || (StringUtils.isNotBlank(eff.getZoneId()) && req.getZoneId().trim().equals(eff.getZoneId().trim()))) {
                    req.setSubnetId(eff.getSubnetId());
                }
            }
            if (req.getSystemDiskGb() == null && eff.getSystemDiskGb() != null) {
                req.setSystemDiskGb(eff.getSystemDiskGb());
            }
            if (req.getDataDiskGb() == null && eff.getDataDiskGb() != null) {
                req.setDataDiskGb(eff.getDataDiskGb());
            }
        } catch (Exception ex) {
            logger.debug("读取适配器运行期启动配置失败，回落至本地 YAML 默认项: {}", ex.getMessage());
        }
    }

    private static String resolveRoleScope(CreateCloudVmRequest req) {
        if (req.getZonePlan() != null) {
            return "DATA";
        }
        String role = req.getPlacementRole();
        if ("PRIMARY".equalsIgnoreCase(role) || "REPLICA".equalsIgnoreCase(role) || "DATA".equalsIgnoreCase(role)) {
            return "DATA";
        }
        if ("SENTINEL".equalsIgnoreCase(role)) {
            return "SENTINEL";
        }
        return "DEFAULT";
    }

    private void applyLaunchDefaults(CreateCloudVmRequest req, String providerCode) {
        if (StringUtils.isBlank(providerCode)) {
            return;
        }
        CloudAdaptorProperties.ProviderDefaults defaults = properties.getDefaults().get(providerCode);
        if (defaults == null) {
            return;
        }
        if (StringUtils.isBlank(req.getInstanceType()) && StringUtils.isNotBlank(defaults.getInstanceType())) {
            req.setInstanceType(defaults.getInstanceType());
        }
        if (StringUtils.isBlank(req.getImageId()) && StringUtils.isNotBlank(defaults.getImageId())) {
            req.setImageId(defaults.getImageId());
        }
        boolean hasMultiZonePlan = req.getZonePlan() != null
                || (req.getZoneSubnets() != null && !req.getZoneSubnets().isEmpty());
        if (!hasMultiZonePlan && StringUtils.isBlank(req.getZoneId()) && StringUtils.isNotBlank(defaults.getZoneId())) {
            req.setZoneId(defaults.getZoneId());
        }
        if (req.getSystemDiskGb() == null && defaults.getSystemDiskGb() != null) {
            req.setSystemDiskGb(defaults.getSystemDiskGb());
        }
        if (req.getDataDiskGb() == null && defaults.getDataDiskGb() != null) {
            req.setDataDiskGb(defaults.getDataDiskGb());
        }
    }

    private boolean verifySshLogin(String ip) {
        for (int attempt = 1; attempt <= SSH_CHECK_ATTEMPTS; attempt++) {
            try {
                SSHTemplate.Result res = sshService.executeWithResult(ip, "ls / | wc -l");
                if (res != null && res.isSuccess()) {
                    return true;
                }
            } catch (Exception ex) {
                logger.warn("SSH 连通性校验第 {}/{} 次失败: ip={}, reason={}", attempt, SSH_CHECK_ATTEMPTS, ip, ex.getMessage());
            }
            if (attempt < SSH_CHECK_ATTEMPTS && sshRetryDelayMs > 0) {
                try {
                    Thread.sleep(sshRetryDelayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    String computeRoomName(String providerCode, String regionId, String zoneId) {
        boolean regionLevel = "region".equalsIgnoreCase(properties.getRoomLevel());
        String raw;
        if ("docker".equalsIgnoreCase(providerCode)) {
            raw = regionLevel
                    ? "docker-" + safe(regionId)
                    : "docker-" + (StringUtils.isBlank(zoneId) ? "devnet" : zoneId.trim());
        } else {
            raw = regionLevel
                    ? safe(regionId)
                    : (StringUtils.isBlank(zoneId) ? safe(regionId) : zoneId.trim());
        }
        if (StringUtils.isBlank(raw)) {
            raw = "cloud-default";
        }
        return truncate(raw, ROOM_NAME_MAX_LEN);
    }

    private static int mapDisType(String osType) {
        if (osType != null && osType.toLowerCase().contains("ubuntu")) {
            return MachineInfoEnum.DisTypeEnum.UBUNTU.getType();
        }
        return MachineInfoEnum.DisTypeEnum.CENTOS.getType();
    }

    private static String resolveOperator(String providerCode) {
        if ("aliyun".equalsIgnoreCase(providerCode)) {
            return "阿里云";
        }
        if ("aws".equalsIgnoreCase(providerCode)) {
            return "AWS";
        }
        if ("docker".equalsIgnoreCase(providerCode)) {
            return "本地Docker";
        }
        return safe(providerCode);
    }

    private static boolean matchesVmId(String extraDesc, Long vmId) {
        if (StringUtils.isBlank(extraDesc) || vmId == null) {
            return false;
        }
        return Pattern.compile("\\bvmId=" + vmId + "\\b").matcher(extraDesc).find();
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen);
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
