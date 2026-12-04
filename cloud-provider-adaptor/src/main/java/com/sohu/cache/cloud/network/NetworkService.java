package com.sohu.cache.cloud.network;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.credential.CredentialService;
import com.sohu.cache.cloud.network.dao.CloudSubnetDao;
import com.sohu.cache.cloud.network.dao.CloudVpcDao;
import com.sohu.cache.cloud.network.dto.CreateSubnetRequest;
import com.sohu.cache.cloud.network.dto.CreateVpcRequest;
import com.sohu.cache.cloud.network.dto.SubnetVO;
import com.sohu.cache.cloud.network.dto.SyncNetworkResponse;
import com.sohu.cache.cloud.network.dto.VpcVO;
import com.sohu.cache.cloud.network.entity.CloudSubnet;
import com.sohu.cache.cloud.network.entity.CloudVpc;
import com.sohu.cache.cloud.operation.OperationAction;
import com.sohu.cache.cloud.operation.OperationService;
import com.sohu.cache.cloud.operation.PageOffset;
import com.sohu.cache.cloud.operation.RequestFingerprint;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.CloudProviderRegistry;
import com.sohu.cache.cloud.provider.docker.DockerCloudProvider;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.vm.NetworkGuard;
import com.sohu.cache.cloud.vm.dao.CloudVmDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * VPC 与子网编排服务：支持列表查询、云上存量同步纳管（managed=0）及异步创建/删除（managed=1）
 */
@Service
public class NetworkService {

    private static final Logger log = LoggerFactory.getLogger(NetworkService.class);

    private static final Pattern CIDR_PATTERN =
            Pattern.compile("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)/([0-9]|[1-2][0-9]|3[0-2])$");

    /**
     * 创建类请求的成功操作新鲜窗口：参数完全相同的创建请求在该窗口内重复提交时复用原操作，
     * 窗口之外视为新的创建意图（会真正再建一个云资源）
     */
    static final Duration IDEMPOTENCY_SUCCESS_WINDOW = Duration.ofMinutes(5);

    private final CloudVpcDao vpcDao;
    private final CloudSubnetDao subnetDao;
    private final CloudVmDao vmDao;
    private final CredentialService credentialService;
    private final CloudProviderRegistry providerRegistry;
    private final OperationService operationService;
    private final NetworkGuard networkGuard;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public NetworkService(CloudVpcDao vpcDao,
                          CloudSubnetDao subnetDao,
                          CloudVmDao vmDao,
                          CredentialService credentialService,
                          CloudProviderRegistry providerRegistry,
                          OperationService operationService,
                          NetworkGuard networkGuard) {
        this.vpcDao = vpcDao;
        this.subnetDao = subnetDao;
        this.vmDao = vmDao;
        this.credentialService = credentialService;
        this.providerRegistry = providerRegistry;
        this.operationService = operationService;
        this.networkGuard = networkGuard;
    }

    public NetworkService(CloudVpcDao vpcDao,
                          CloudSubnetDao subnetDao,
                          CredentialService credentialService,
                          CloudProviderRegistry providerRegistry,
                          OperationService operationService,
                          NetworkGuard networkGuard) {
        this(vpcDao, subnetDao, null, credentialService, providerRegistry, operationService, networkGuard);
    }

    public NetworkService(CloudVpcDao vpcDao,
                          CloudSubnetDao subnetDao,
                          CredentialService credentialService,
                          CloudProviderRegistry providerRegistry,
                          OperationService operationService) {
        this(vpcDao, subnetDao, null, credentialService, providerRegistry, operationService, null);
    }

    public PageResult<VpcVO> listVpcs(Long credentialId, String regionId, String vpcId, int page, int size) {
        PageOffset pageOffset = PageOffset.of(page, size);

        String trimmedRegion = trimToNull(regionId);
        String trimmedVpc = trimToNull(vpcId);
        long total = vpcDao.countPage(credentialId, trimmedRegion, trimmedVpc);
        List<CloudVpc> rows = total == 0
                ? Collections.<CloudVpc>emptyList()
                : vpcDao.selectPage(credentialId, trimmedRegion, trimmedVpc, pageOffset.getOffset(), pageOffset.getSize());
        List<VpcVO> items = new ArrayList<VpcVO>(rows.size());
        for (CloudVpc row : rows) {
            items.add(VpcVO.from(row));
        }
        return PageResult.of(total, pageOffset.getPage(), pageOffset.getSize(), items);
    }

    public SyncNetworkResponse syncVpcs(Long credentialId, String regionId) {
        String region = requireText(regionId, "regionId");
        CloudCredential cred = credentialService.loadDto(credentialId);
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        List<Vpc> liveVpcs = provider.listVpcs(cred, region, null);
        if (liveVpcs == null || liveVpcs.isEmpty()) {
            return new SyncNetworkResponse(0, 0);
        }

        int synced = 0;
        int adopted = 0;
        for (Vpc live : liveVpcs) {
            if (live == null || isBlank(live.getVpcId())) {
                continue;
            }
            CloudVpc existing = vpcDao.selectByCloudId(cred.getProviderCode(), region, live.getVpcId());
            if (existing == null) {
                CloudVpc row = new CloudVpc();
                row.setCredentialId(credentialId);
                row.setProviderCode(cred.getProviderCode());
                row.setRegionId(region);
                row.setVpcId(live.getVpcId());
                row.setVpcName(live.getName());
                row.setCidrBlock(live.getCidrBlock() == null ? "" : live.getCidrBlock());
                row.setIsDefault(live.isDefault() ? 1 : 0);
                row.setStatus(live.getStatus() == null ? NetworkResourceStatus.AVAILABLE : live.getStatus());
                row.setManaged(0);
                vpcDao.insert(row);
                adopted++;
            } else {
                existing.setCredentialId(resolveOwnerCredentialId(existing.getCredentialId(), credentialId, "VPC", live.getVpcId()));
                existing.setVpcName(live.getName());
                if (!isBlank(live.getCidrBlock())) {
                    existing.setCidrBlock(live.getCidrBlock());
                }
                existing.setIsDefault(live.isDefault() ? 1 : 0);
                if (!isBlank(live.getStatus()) && !NetworkResourceStatus.isInFlight(existing.getStatus())) {
                    existing.setStatus(live.getStatus());
                }
                // 保持已有 managed 标记不变（自建=1，纳管=0）
                vpcDao.updateById(existing);
            }
            synced++;
        }
        return new SyncNetworkResponse(synced, adopted);
    }

    public OperationVO createVpc(CreateVpcRequest req, String clientKey) {
        validateCidr(req.getCidrBlock());
        String region = req.getRegionId().trim();
        if (networkGuard != null) {
            networkGuard.checkCreateVpc(region);
        }
        CloudCredential cred = credentialService.loadDtoForWrite(req.getCredentialId());
        if (DockerCloudProvider.CODE.equalsIgnoreCase(cred.getProviderCode())) {
            throw new CpaException(ErrorCode.CONFLICT, "本地 Docker 模式不支持创建新 VPC，请调用 /v1/vpcs/sync 纳管 vpc-local");
        }
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        Map<String, Object> summary = vpcCreateSummary(req, region);
        String fingerprint = RequestFingerprint.compute(summary);
        OperationVO reusable = operationService.findReusableCreate(cred.getId(), region,
                OperationAction.CREATE_VPC, fingerprint, IDEMPOTENCY_SUCCESS_WINDOW);
        if (reusable != null) {
            log.info("重复的 VPC 创建请求复用已有操作: operationId={}, credentialId={}, region={}",
                    reusable.getId(), cred.getId(), region);
            return reusable;
        }
        summary.put(RequestFingerprint.FIELD, fingerprint);
        String requestJson = toSafeJson(summary);

        final AtomicReference<String> createdVpcId = new AtomicReference<String>();
        try {
            return operationService.submit(
                    OperationAction.CREATE_VPC,
                    cred.getId(),
                    cred.getProviderCode(),
                    region,
                    null,
                    null,
                    requestJson,
                    clientKey,
                    op -> {
                        String cloudVpcId = provider.createVpc(cred, region, req.getName().trim(),
                                req.getCidrBlock().trim(), req.getDescription());
                        createdVpcId.set(cloudVpcId);
                        CloudVpc entity = new CloudVpc();
                        entity.setCredentialId(cred.getId());
                        entity.setProviderCode(cred.getProviderCode());
                        entity.setRegionId(region);
                        entity.setVpcId(cloudVpcId);
                        entity.setVpcName(req.getName().trim());
                        entity.setCidrBlock(req.getCidrBlock().trim());
                        entity.setIsDefault(0);
                        entity.setStatus(NetworkResourceStatus.PENDING);
                        entity.setManaged(1);
                        vpcDao.insert(entity);

                        Map<String, Object> res = new LinkedHashMap<String, Object>();
                        res.put("id", entity.getId());
                        res.put("vpcId", cloudVpcId);
                        return new OperationService.SyncOutcome(cloudVpcId, null, null, null, toSafeJson(res));
                    });
        } catch (RuntimeException ex) {
            // 行已落库但操作最终失败：标记为 Failed，避免对外报告一个可能并不存在的可用资源
            markVpcCreateFailed(cred.getProviderCode(), region, createdVpcId.get());
            throw ex;
        }
    }

    private void markVpcCreateFailed(String providerCode, String regionId, String vpcId) {
        if (vpcId == null) {
            // 厂商创建即失败：不会落库行，无需标记
            return;
        }
        CloudVpc row = vpcDao.selectByCloudId(providerCode, regionId, vpcId);
        if (row != null) {
            vpcDao.updateStatus(row.getId(), NetworkResourceStatus.FAILED);
            log.warn("VPC 创建操作失败，资源行标记为 Failed: vpcId={}, rowId={}", vpcId, row.getId());
        }
    }

    public OperationVO deleteVpc(Long id, String clientKey) {
        CloudVpc vpc = vpcDao.selectById(id);
        if (vpc == null) {
            throw new CpaException(ErrorCode.NOT_FOUND, "VPC 记录不存在: " + id);
        }
        if (vpc.getManaged() == null || vpc.getManaged() == 0) {
            throw new CpaException(ErrorCode.CONFLICT, "该 VPC 为仅纳管资源(managed=0)，禁止通过适配器删除");
        }
        long subnetCount = subnetDao.countByVpc(vpc.getProviderCode(), vpc.getRegionId(), vpc.getVpcId());
        if (subnetCount > 0) {
            throw new CpaException(ErrorCode.CONFLICT, "该 VPC 下仍有 " + subnetCount + " 个子网，请先删除子网");
        }
        if (vmDao != null) {
            long vmCount = vmDao.countActiveByVpc(vpc.getProviderCode(), vpc.getRegionId(), vpc.getVpcId());
            if (vmCount > 0) {
                throw new CpaException(ErrorCode.CONFLICT, "该 VPC 下仍有 " + vmCount + " 台活跃云主机，请先销毁云主机");
            }
        }
        CloudCredential cred = credentialService.loadDto(vpc.getCredentialId());
        CloudProvider provider = providerRegistry.get(vpc.getProviderCode());

        Map<String, Object> reqSummary = new LinkedHashMap<String, Object>();
        reqSummary.put("id", id);
        reqSummary.put("vpcId", vpc.getVpcId());

        return operationService.submit(
                OperationAction.DELETE_VPC,
                vpc.getCredentialId(),
                vpc.getProviderCode(),
                vpc.getRegionId(),
                vpc.getVpcId(),
                null,
                toSafeJson(reqSummary),
                clientKey,
                op -> {
                    provider.deleteVpc(cred, vpc.getRegionId(), vpc.getVpcId());
                    vpcDao.updateStatus(vpc.getId(), NetworkResourceStatus.DELETING);
                    return OperationService.SyncOutcome.single(vpc.getVpcId());
                });
    }

    public PageResult<SubnetVO> listSubnets(Long credentialId,
                                            String regionId,
                                            String vpcId,
                                            String zoneId,
                                            int page,
                                            int size) {
        PageOffset pageOffset = PageOffset.of(page, size);

        String trimmedRegion = trimToNull(regionId);
        String trimmedVpc = trimToNull(vpcId);
        String trimmedZone = trimToNull(zoneId);
        long total = subnetDao.countPage(credentialId, trimmedRegion, trimmedVpc, trimmedZone);
        List<CloudSubnet> rows = total == 0
                ? Collections.<CloudSubnet>emptyList()
                : subnetDao.selectPage(credentialId, trimmedRegion, trimmedVpc, trimmedZone,
                        pageOffset.getOffset(), pageOffset.getSize());
        List<SubnetVO> items = new ArrayList<SubnetVO>(rows.size());
        for (CloudSubnet row : rows) {
            items.add(SubnetVO.from(row));
        }
        return PageResult.of(total, pageOffset.getPage(), pageOffset.getSize(), items);
    }

    public SyncNetworkResponse syncSubnets(Long credentialId, String regionId, String vpcId) {
        String region = requireText(regionId, "regionId");
        String filterVpc = trimToNull(vpcId);
        CloudCredential cred = credentialService.loadDto(credentialId);
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        List<Subnet> liveSubnets = provider.listSubnets(cred, region, filterVpc, null);
        if (liveSubnets == null || liveSubnets.isEmpty()) {
            return new SyncNetworkResponse(0, 0);
        }

        int synced = 0;
        int adopted = 0;
        for (Subnet live : liveSubnets) {
            if (live == null || isBlank(live.getSubnetId())) {
                continue;
            }
            CloudSubnet existing = subnetDao.selectByCloudId(cred.getProviderCode(), region, live.getSubnetId());
            if (existing == null) {
                CloudSubnet row = new CloudSubnet();
                row.setCredentialId(credentialId);
                row.setProviderCode(cred.getProviderCode());
                row.setRegionId(region);
                row.setZoneId(live.getZoneId() == null ? "" : live.getZoneId());
                row.setVpcId(live.getVpcId() == null ? "" : live.getVpcId());
                row.setSubnetId(live.getSubnetId());
                row.setSubnetName(live.getName());
                row.setCidrBlock(live.getCidrBlock() == null ? "" : live.getCidrBlock());
                row.setAvailableIpCount(live.getAvailableIpCount());
                row.setStatus(NetworkResourceStatus.AVAILABLE);
                row.setManaged(0);
                subnetDao.insert(row);
                adopted++;
            } else {
                existing.setCredentialId(resolveOwnerCredentialId(existing.getCredentialId(), credentialId, "子网", live.getSubnetId()));
                if ("gcp".equalsIgnoreCase(cred.getProviderCode())) {
                    existing.setZoneId("");
                } else if (!isBlank(live.getZoneId())) {
                    existing.setZoneId(live.getZoneId());
                }
                if (!isBlank(live.getVpcId())) {
                    existing.setVpcId(live.getVpcId());
                }
                existing.setSubnetName(live.getName());
                if (!isBlank(live.getCidrBlock())) {
                    existing.setCidrBlock(live.getCidrBlock());
                }
                existing.setAvailableIpCount(live.getAvailableIpCount());
                if (!NetworkResourceStatus.isInFlight(existing.getStatus())) {
                    existing.setStatus(NetworkResourceStatus.AVAILABLE);
                }
                subnetDao.updateById(existing);
            }
            synced++;
        }
        return new SyncNetworkResponse(synced, adopted);
    }

    public OperationVO createSubnet(CreateSubnetRequest req, String clientKey) {
        validateCidr(req.getCidrBlock());
        String region = req.getRegionId().trim();
        String rawZone = req.getZoneId() == null ? "" : req.getZoneId().trim();
        String vpcId = req.getVpcId().trim();
        if (networkGuard != null) {
            networkGuard.checkTargetVpc(region, vpcId);
        }
        CloudCredential cred = credentialService.loadDtoForWrite(req.getCredentialId());
        if (DockerCloudProvider.CODE.equalsIgnoreCase(cred.getProviderCode())) {
            throw new CpaException(ErrorCode.CONFLICT, "本地 Docker 模式不支持创建新子网，请调用 /v1/subnets/sync 纳管预设子网");
        }
        boolean isGcp = "gcp".equalsIgnoreCase(cred.getProviderCode());
        if (!isGcp && isBlank(rawZone)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "zoneId 不能为空");
        }
        // GCP 子网为区域级（跨可用区共享），持久化 zone_id 为空串以允许该区域任意可用区调度
        String persistedZone = isGcp ? "" : rawZone;
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        Map<String, Object> summary = subnetCreateSummary(req, region, persistedZone);
        String fingerprint = RequestFingerprint.compute(summary);
        OperationVO reusable = operationService.findReusableCreate(cred.getId(), region,
                OperationAction.CREATE_SUBNET, fingerprint, IDEMPOTENCY_SUCCESS_WINDOW);
        if (reusable != null) {
            log.info("重复的子网创建请求复用已有操作: operationId={}, credentialId={}, region={}",
                    reusable.getId(), cred.getId(), region);
            return reusable;
        }
        summary.put(RequestFingerprint.FIELD, fingerprint);
        String requestJson = toSafeJson(summary);

        final AtomicReference<String> createdSubnetId = new AtomicReference<String>();
        try {
            return operationService.submit(
                    OperationAction.CREATE_SUBNET,
                    cred.getId(),
                    cred.getProviderCode(),
                    region,
                    null,
                    null,
                    requestJson,
                    clientKey,
                    op -> {
                        String cloudSubnetId = provider.createSubnet(cred, region, persistedZone, vpcId,
                                req.getName().trim(), req.getCidrBlock().trim());
                        createdSubnetId.set(cloudSubnetId);
                        CloudSubnet entity = new CloudSubnet();
                        entity.setCredentialId(cred.getId());
                        entity.setProviderCode(cred.getProviderCode());
                        entity.setRegionId(region);
                        entity.setZoneId(persistedZone);
                        entity.setVpcId(vpcId);
                        entity.setSubnetId(cloudSubnetId);
                        entity.setSubnetName(req.getName().trim());
                        entity.setCidrBlock(req.getCidrBlock().trim());
                        entity.setStatus(NetworkResourceStatus.PENDING);
                        entity.setManaged(1);
                        subnetDao.insert(entity);

                        Map<String, Object> res = new LinkedHashMap<String, Object>();
                        res.put("id", entity.getId());
                        res.put("subnetId", cloudSubnetId);
                        return new OperationService.SyncOutcome(cloudSubnetId, null, null, null, toSafeJson(res));
                    });
        } catch (RuntimeException ex) {
            // 行已落库但操作最终失败：标记为 Failed，避免对外报告一个可能并不存在的可用资源
            markSubnetCreateFailed(cred.getProviderCode(), region, createdSubnetId.get());
            throw ex;
        }
    }

    private void markSubnetCreateFailed(String providerCode, String regionId, String subnetId) {
        if (subnetId == null) {
            // 厂商创建即失败：不会落库行，无需标记
            return;
        }
        CloudSubnet row = subnetDao.selectByCloudId(providerCode, regionId, subnetId);
        if (row != null) {
            subnetDao.updateStatus(row.getId(), NetworkResourceStatus.FAILED);
            log.warn("子网创建操作失败，资源行标记为 Failed: subnetId={}, rowId={}", subnetId, row.getId());
        }
    }

    public OperationVO deleteSubnet(Long id, String clientKey) {
        CloudSubnet subnet = subnetDao.selectById(id);
        if (subnet == null) {
            throw new CpaException(ErrorCode.NOT_FOUND, "子网记录不存在: " + id);
        }
        if (subnet.getManaged() == null || subnet.getManaged() == 0) {
            throw new CpaException(ErrorCode.CONFLICT, "该子网为仅纳管资源(managed=0)，禁止通过适配器删除");
        }
        if (vmDao != null) {
            long vmCount = vmDao.countActiveBySubnet(subnet.getProviderCode(), subnet.getRegionId(), subnet.getSubnetId());
            if (vmCount > 0) {
                throw new CpaException(ErrorCode.CONFLICT, "该子网下仍有 " + vmCount + " 台活跃云主机，请先销毁云主机");
            }
        }
        CloudCredential cred = credentialService.loadDto(subnet.getCredentialId());
        CloudProvider provider = providerRegistry.get(subnet.getProviderCode());

        Map<String, Object> reqSummary = new LinkedHashMap<String, Object>();
        reqSummary.put("id", id);
        reqSummary.put("subnetId", subnet.getSubnetId());

        return operationService.submit(
                OperationAction.DELETE_SUBNET,
                subnet.getCredentialId(),
                subnet.getProviderCode(),
                subnet.getRegionId(),
                subnet.getSubnetId(),
                null,
                toSafeJson(reqSummary),
                clientKey,
                op -> {
                    provider.deleteSubnet(cred, subnet.getRegionId(), subnet.getSubnetId());
                    subnetDao.updateStatus(subnet.getId(), NetworkResourceStatus.DELETING);
                    return OperationService.SyncOutcome.single(subnet.getSubnetId());
                });
    }

    /**
     * 供启动校验使用：优先从 cloud_subnet 本地库读取目标 VPC 下的子网，若库中为空则实时查询云厂商并补齐视图
     */
    public Map<String, Subnet> loadSubnetsByVpc(CloudCredential cred, String regionId, String vpcId) {
        Map<String, Subnet> byId = new LinkedHashMap<String, Subnet>();
        List<CloudSubnet> dbRows = subnetDao.selectByVpc(cred.getProviderCode(), regionId, vpcId);
        if (dbRows != null && !dbRows.isEmpty()) {
            for (CloudSubnet row : dbRows) {
                byId.put(row.getSubnetId(), new Subnet(
                        row.getSubnetId(), row.getVpcId(), row.getZoneId(),
                        row.getSubnetName(), row.getCidrBlock(),
                        row.getAvailableIpCount() == null ? 0 : row.getAvailableIpCount()));
            }
            return byId;
        }
        CloudProvider provider = providerRegistry.get(cred.getProviderCode());
        List<Subnet> live = provider.listSubnets(cred, regionId, vpcId, null);
        if (live != null) {
            for (Subnet s : live) {
                if (s != null && !isBlank(s.getSubnetId())) {
                    byId.put(s.getSubnetId(), s);
                }
            }
        }
        return byId;
    }

    /**
     * 资源归属保护：cloud_vpc / cloud_subnet 的唯一键不含 credential_id，一行只能有一个归属。
     * 因此已归属其它凭证的行不允许被本次同步改写归属（否则原凭证的列表会凭空变空，
     * 且另一个凭证可以删除原凭证创建的资源）；本次同步只刷新名称、CIDR、状态等属性。
     *
     * @param ownerCredentialId 行当前归属的凭证
     * @param syncingCredentialId 本次同步使用的凭证
     * @return 该行应当保留的归属凭证
     */
    private Long resolveOwnerCredentialId(Long ownerCredentialId,
                                          Long syncingCredentialId,
                                          String resourceType,
                                          String resourceId) {
        if (ownerCredentialId == null) {
            // 无归属的历史行由本次同步的凭证接管
            return syncingCredentialId;
        }
        if (!ownerCredentialId.equals(syncingCredentialId)) {
            log.warn("跳过跨凭证资源归属改写: type={}, id={}, 行归属凭证={}, 本次同步凭证={}",
                    resourceType, resourceId, ownerCredentialId, syncingCredentialId);
            return ownerCredentialId;
        }
        return syncingCredentialId;
    }

    private static void validateCidr(String cidr) {
        if (isBlank(cidr) || !CIDR_PATTERN.matcher(cidr.trim()).matches()) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "无效的 CIDR 网段格式: " + cidr);
        }
    }

    private Map<String, Object> vpcCreateSummary(CreateVpcRequest req, String region) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("action", OperationAction.CREATE_VPC.name());
        m.put("credentialId", req.getCredentialId());
        m.put("regionId", region);
        m.put("name", req.getName() == null ? null : req.getName().trim());
        m.put("cidrBlock", req.getCidrBlock() == null ? null : req.getCidrBlock().trim());
        m.put("description", req.getDescription() == null ? null : req.getDescription().trim());
        return m;
    }

    private Map<String, Object> subnetCreateSummary(CreateSubnetRequest req, String region, String persistedZone) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("action", OperationAction.CREATE_SUBNET.name());
        m.put("credentialId", req.getCredentialId());
        m.put("regionId", region);
        m.put("zoneId", persistedZone);
        m.put("vpcId", req.getVpcId() == null ? null : req.getVpcId().trim());
        m.put("name", req.getName() == null ? null : req.getName().trim());
        m.put("cidrBlock", req.getCidrBlock() == null ? null : req.getCidrBlock().trim());
        return m;
    }

    private String toSafeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private static String requireText(String val, String field) {
        if (isBlank(val)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, field + " 不能为空");
        }
        return val.trim();
    }

    private static String trimToNull(String val) {
        if (val == null) {
            return null;
        }
        String t = val.trim();
        return t.isEmpty() ? null : t;
    }

    private static boolean isBlank(String val) {
        return val == null || val.trim().isEmpty();
    }
}
