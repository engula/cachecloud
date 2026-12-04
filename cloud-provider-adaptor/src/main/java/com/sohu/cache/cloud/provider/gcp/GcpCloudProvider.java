package com.sohu.cache.cloud.provider.gcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.config.CpaProperties;
import com.sohu.cache.cloud.provider.CallerIdentity;
import com.sohu.cache.cloud.provider.CloudProvider;
import com.sohu.cache.cloud.provider.ProviderException;
import com.sohu.cache.cloud.provider.model.CloudCredential;
import com.sohu.cache.cloud.provider.model.Image;
import com.sohu.cache.cloud.provider.model.InstanceSpec;
import com.sohu.cache.cloud.provider.model.Region;
import com.sohu.cache.cloud.provider.model.RunVmRequest;
import com.sohu.cache.cloud.provider.model.SecurityGroupSpec;
import com.sohu.cache.cloud.provider.model.SshKeyPairRef;
import com.sohu.cache.cloud.provider.model.Subnet;
import com.sohu.cache.cloud.provider.model.VmFilter;
import com.sohu.cache.cloud.provider.model.VmInstance;
import com.sohu.cache.cloud.provider.model.Vpc;
import com.sohu.cache.cloud.provider.model.Zone;
import com.sohu.cache.cloud.security.HmacSigner;
import com.sohu.cache.cloud.vm.SshKeyPairService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * GCP (Google Cloud Platform) Compute Engine v1 云厂商实现（§3.9b, §3.10, §3.17）：
 * 覆盖凭证校验、区域/可用区/规格/镜像查询、VPC/子网、基于网络标签的幂等防火墙规则、
 * 以及基于 cloud-init metadata（原始文本 user-data）的云主机全生命周期管理。
 */
@Component("gcpCloudProvider")
public class GcpCloudProvider implements CloudProvider {

    public static final String CODE = "gcp";
    private static final Logger log = LoggerFactory.getLogger(GcpCloudProvider.class);
    private static final int MAX_PAGES = 20;

    private final GcpClientFactory clientFactory;
    private final CpaProperties properties;

    public GcpCloudProvider(GcpClientFactory clientFactory, CpaProperties properties) {
        this.clientFactory = clientFactory;
        this.properties = properties == null ? new CpaProperties() : properties;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String displayName() {
        return "GCP (Google Cloud Platform)";
    }

    // ---- 凭证校验与元数据 ----

    @Override
    public CallerIdentity verifyCredential(CloudCredential credential) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String projectId = client.getProjectId();
        JsonNode project = client.get("/projects/" + GcpComputeClient.urlEncode(projectId));
        String resolvedProject = (project != null && project.has("name") && !isBlank(project.get("name").asText(null)))
                ? project.get("name").asText().trim()
                : projectId;
        String email = client.getPrincipalEmail();
        String arn = "gcp:project:" + resolvedProject + ":sa:" + email;
        return new CallerIdentity(resolvedProject, email, arn);
    }

    @Override
    public List<Region> listRegions(CloudCredential credential) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        List<JsonNode> items = client.getPaginatedItems(
                "/projects/" + GcpComputeClient.urlEncode(client.getProjectId()) + "/regions", MAX_PAGES);
        List<Region> result = new ArrayList<Region>();
        for (JsonNode item : items) {
            if (!"UP".equalsIgnoreCase(item.path("status").asText("UP"))) {
                continue;
            }
            Region mapped = GcpModelMapper.toRegion(item);
            if (mapped != null) {
                result.add(mapped);
            }
        }
        return result;
    }

    @Override
    public List<Zone> listZones(CloudCredential credential, String regionId) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        List<JsonNode> items = client.getPaginatedItems(
                "/projects/" + GcpComputeClient.urlEncode(client.getProjectId()) + "/zones", MAX_PAGES);
        List<Zone> result = new ArrayList<Zone>();
        String targetRegion = isBlank(regionId) ? null : regionId.trim();
        for (JsonNode item : items) {
            if (!"UP".equalsIgnoreCase(item.path("status").asText("UP"))) {
                continue;
            }
            Zone mapped = GcpModelMapper.toZone(targetRegion, item);
            if (mapped != null && (targetRegion == null || targetRegion.equalsIgnoreCase(mapped.getRegionId()))) {
                result.add(mapped);
            }
        }
        return result;
    }

    @Override
    public List<InstanceSpec> listInstanceSpecs(CloudCredential credential, String regionId, String zoneId) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String proj = GcpComputeClient.urlEncode(client.getProjectId());
        if (!isBlank(zoneId)) {
            List<JsonNode> items = client.getPaginatedItems(
                    "/projects/" + proj + "/zones/" + GcpComputeClient.urlEncode(zoneId.trim()) + "/machineTypes",
                    MAX_PAGES);
            List<InstanceSpec> result = new ArrayList<InstanceSpec>(items.size());
            for (JsonNode item : items) {
                InstanceSpec spec = GcpModelMapper.toInstanceSpec(item, true);
                if (spec != null) {
                    result.add(spec);
                }
            }
            return result;
        }

        // 未指定 zoneId 时聚合该 region 下所有可用区的 machineTypes 并按名称去重
        Map<String, List<JsonNode>> agg = client.getAggregatedItems(
                "/projects/" + proj + "/aggregated/machineTypes", "machineTypes", MAX_PAGES);
        Map<String, InstanceSpec> dedup = new LinkedHashMap<String, InstanceSpec>();
        String targetRegion = isBlank(regionId) ? null : regionId.trim();
        for (Map.Entry<String, List<JsonNode>> entry : agg.entrySet()) {
            String scopeZone = GcpModelMapper.lastSegment(entry.getKey());
            if (targetRegion != null && !targetRegion.equalsIgnoreCase(GcpModelMapper.regionFromZone(scopeZone))) {
                continue;
            }
            for (JsonNode item : entry.getValue()) {
                InstanceSpec spec = GcpModelMapper.toInstanceSpec(item, true);
                if (spec != null && !dedup.containsKey(spec.getInstanceType())) {
                    dedup.put(spec.getInstanceType(), spec);
                }
            }
        }
        return new ArrayList<InstanceSpec>(dedup.values());
    }

    @Override
    public List<Image> listImages(CloudCredential credential, String regionId, String osType) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        List<String> imageProjects = resolveImageProjects();
        String filterOs = isBlank(osType) ? null : osType.trim().toLowerCase(Locale.ROOT);
        List<Image> result = new ArrayList<Image>();
        for (String imgProject : imageProjects) {
            List<JsonNode> items = client.getPaginatedItems(
                    "/projects/" + GcpComputeClient.urlEncode(imgProject) + "/global/images?maxResults=500", 5);
            for (JsonNode item : items) {
                Image mapped = GcpModelMapper.toImage(imgProject, item);
                if (mapped != null && (filterOs == null || filterOs.equalsIgnoreCase(mapped.getOsType()))) {
                    result.add(mapped);
                }
            }
        }
        return result;
    }

    // ---- 网络 ----

    @Override
    public List<Vpc> listVpcs(CloudCredential credential, String regionId, Collection<String> vpcIds) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        List<JsonNode> items = client.getPaginatedItems(
                "/projects/" + GcpComputeClient.urlEncode(client.getProjectId()) + "/global/networks", MAX_PAGES);
        Set<String> idFilter = (vpcIds == null || vpcIds.isEmpty())
                ? Collections.<String>emptySet()
                : new HashSet<String>(vpcIds);
        List<Vpc> result = new ArrayList<Vpc>();
        for (JsonNode item : items) {
            Vpc mapped = GcpModelMapper.toVpc(item);
            if (mapped != null && (idFilter.isEmpty() || idFilter.contains(mapped.getVpcId()))) {
                result.add(mapped);
            }
        }
        return result;
    }

    @Override
    public String createVpc(CloudCredential credential, String regionId, String name, String cidr, String description) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String vpcName = GcpModelMapper.sanitizeRfc1035Name(name, "cpa-vpc");
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", vpcName);
        if (!isBlank(description)) {
            body.put("description", description.trim());
        }
        body.put("autoCreateSubnetworks", false);
        body.put("routingConfig", Collections.singletonMap("routingMode", "REGIONAL"));

        client.post("/projects/" + GcpComputeClient.urlEncode(client.getProjectId()) + "/global/networks", body);
        return vpcName;
    }

    @Override
    public void deleteVpc(CloudCredential credential, String regionId, String vpcId) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        client.delete("/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                + "/global/networks/" + GcpComputeClient.urlEncode(vpcId));
    }

    @Override
    public List<Subnet> listSubnets(CloudCredential credential, String regionId, String vpcId, String zoneId) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String effectiveRegion = isBlank(regionId) ? clientFactory.defaultRegion() : regionId.trim();
        List<JsonNode> items = client.getPaginatedItems(
                "/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                        + "/regions/" + GcpComputeClient.urlEncode(effectiveRegion) + "/subnetworks", MAX_PAGES);
        List<Subnet> result = new ArrayList<Subnet>();
        for (JsonNode item : items) {
            Subnet mapped = GcpModelMapper.toSubnet(item);
            if (mapped != null && (isBlank(vpcId) || vpcId.trim().equals(mapped.getVpcId()))) {
                result.add(mapped);
            }
        }
        return result;
    }

    @Override
    public String createSubnet(CloudCredential credential, String regionId, String zoneId, String vpcId, String name, String cidr) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String effectiveRegion = isBlank(regionId) ? clientFactory.defaultRegion() : regionId.trim();
        String subnetName = GcpModelMapper.sanitizeRfc1035Name(name, "cpa-subnet");
        String projectId = client.getProjectId();

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", subnetName);
        body.put("network", "projects/" + projectId + "/global/networks/" + vpcId.trim());
        body.put("ipCidrRange", cidr.trim());

        client.post("/projects/" + GcpComputeClient.urlEncode(projectId)
                + "/regions/" + GcpComputeClient.urlEncode(effectiveRegion) + "/subnetworks", body);
        return subnetName;
    }

    @Override
    public void deleteSubnet(CloudCredential credential, String regionId, String subnetId) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String effectiveRegion = isBlank(regionId) ? clientFactory.defaultRegion() : regionId.trim();
        client.delete("/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                + "/regions/" + GcpComputeClient.urlEncode(effectiveRegion)
                + "/subnetworks/" + GcpComputeClient.urlEncode(subnetId));
    }

    /**
     * GCP 没有独立的 SecurityGroup 对象，使用 VPC 防火墙规则 + 网络标签（targetTags=[sgTag]）实现幂等安全组。
     */
    @Override
    public String ensureSecurityGroup(CloudCredential credential, String regionId, String vpcId, SecurityGroupSpec spec) {
        if (isBlank(vpcId)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP 配置防火墙规则必须指定 vpcId");
        }
        GcpComputeClient client = clientFactory.computeClient(credential);
        String rawName = (spec == null || isBlank(spec.getName())) ? "cachecloud-redis-sg" : spec.getName().trim();
        String sgTag = GcpModelMapper.sanitizeRfc1035Name(rawName, "cachecloud-redis-sg");
        String trimmedVpc = vpcId.trim();
        String vpcHash = HmacSigner.sha256Hex(trimmedVpc.getBytes(StandardCharsets.UTF_8)).substring(0, 6);
        String networkSelfLink = "projects/" + client.getProjectId() + "/global/networks/" + trimmedVpc;

        if (spec != null) {
            List<String> sshCidrs = cleanCidrs(spec.getSshCidrs());
            if (!sshCidrs.isEmpty()) {
                ensureFirewallRule(client,
                        GcpModelMapper.buildFirewallRuleName(sgTag, vpcHash, "ssh"),
                        networkSelfLink, sgTag, "tcp", Collections.singletonList("22"), sshCidrs,
                        "CacheCloud SSH ingress");
            }
            List<String> redisCidrs = cleanCidrs(spec.getRedisCidrs());
            if (!redisCidrs.isEmpty()) {
                ensureFirewallRule(client,
                        GcpModelMapper.buildFirewallRuleName(sgTag, vpcHash, "redis"),
                        networkSelfLink, sgTag, "tcp", Collections.singletonList("6379-65535"), redisCidrs,
                        "CacheCloud Redis ingress");
            }
            // 组内互访规则：sourceRanges 包含全部子网 CIDR（幂等合并，后续新增子网会补进同一条规则）
            List<String> intraCidrs = cleanCidrs(spec.getIntraCidrs());
            if (!intraCidrs.isEmpty()) {
                ensureFirewallRule(client,
                        GcpModelMapper.buildFirewallRuleName(sgTag, vpcHash, "intra"),
                        networkSelfLink, sgTag, "all", null, intraCidrs,
                        "CacheCloud Intra-Subnet ingress");
            }
        }
        return sgTag;
    }

    /**
     * GCE 通过实例 metadata（ssh-keys + cloud-init user-data）注入公钥，无需独立导入区域密钥对对象。
     */
    @Override
    public SshKeyPairRef ensureSshKeyPair(CloudCredential credential, String regionId, String keyPairName, String publicKeyBody) {
        if (isBlank(keyPairName) || isBlank(publicKeyBody)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP SSH 密钥对名称与公钥内容不能为空");
        }
        String fp = SshKeyPairService.publicKeyFingerprint(publicKeyBody.trim());
        return new SshKeyPairRef(keyPairName.trim(), fp, false);
    }

    // ---- 云主机生命周期 ----
    @Override
    public List<VmInstance> listInstances(CloudCredential credential, String regionId, VmFilter filter) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String targetRegion = isBlank(regionId) ? null : regionId.trim();
        String targetZone = (filter == null || isBlank(filter.getZoneId())) ? null : filter.getZoneId().trim();
        String targetVpc = (filter == null || isBlank(filter.getVpcId())) ? null : filter.getVpcId().trim();
        String targetSubnet = (filter == null || isBlank(filter.getSubnetId())) ? null : filter.getSubnetId().trim();
        String targetRole = (filter == null || isBlank(filter.getPlacementRole()))
                ? null
                : filter.getPlacementRole().trim().toUpperCase(Locale.ROOT);
        Set<String> idSet = (filter == null || filter.getInstanceIds() == null || filter.getInstanceIds().isEmpty())
                ? Collections.<String>emptySet()
                : new HashSet<String>(filter.getInstanceIds());
        Set<String> ipSet = (filter == null || filter.getPrivateIps() == null || filter.getPrivateIps().isEmpty())
                ? Collections.<String>emptySet()
                : new HashSet<String>(filter.getPrivateIps());

        // 服务端过滤：轮询每 10 秒就会拉一次全量 aggregated/instances，能下推到 API 的条件必须下推
        String basePath = "/projects/" + GcpComputeClient.urlEncode(client.getProjectId()) + "/aggregated/instances";
        String filterClause = buildInstanceFilterClause(filter, targetRole);
        Map<String, List<JsonNode>> agg = queryAggregatedInstances(client, basePath, filterClause);

        List<VmInstance> result = new ArrayList<VmInstance>();
        for (Map.Entry<String, List<JsonNode>> entry : agg.entrySet()) {
            String scopeZone = GcpModelMapper.lastSegment(entry.getKey());
            if (targetZone != null && !targetZone.equalsIgnoreCase(scopeZone)) {
                continue;
            }
            if (targetRegion != null && !targetRegion.equalsIgnoreCase(GcpModelMapper.regionFromZone(scopeZone))) {
                continue;
            }
            for (JsonNode row : entry.getValue()) {
                VmInstance vm = GcpModelMapper.toVmInstance(row, filter == null ? null : filter.getAction());
                if (vm == null) {
                    continue;
                }
                if (targetVpc != null && !targetVpc.equals(vm.getVpcId())) {
                    continue;
                }
                if (targetSubnet != null && !targetSubnet.equals(vm.getSubnetId())) {
                    continue;
                }
                if (targetRole != null && !targetRole.equalsIgnoreCase(vm.getPlacementRole())) {
                    continue;
                }
                if (!idSet.isEmpty() && !idSet.contains(vm.getInstanceId()) && !idSet.contains(vm.getName())) {
                    continue;
                }
                if (!ipSet.isEmpty() && (vm.getPrivateIp() == null || !ipSet.contains(vm.getPrivateIp()))) {
                    continue;
                }
                result.add(vm);
            }
        }
        return result;
    }

    /**
     * 构造 aggregated/instances 的服务端过滤表达式（只使用 GCE 确定支持的字段：name / labels.*）
     */
    static String buildInstanceFilterClause(VmFilter filter, String targetRole) {
        List<String> clauses = new ArrayList<String>();
        if (filter != null && filter.getInstanceIds() != null && !filter.getInstanceIds().isEmpty()) {
            List<String> nameClauses = new ArrayList<String>();
            for (String rawId : filter.getInstanceIds()) {
                if (isBlank(rawId)) {
                    continue;
                }
                String trimmed = rawId.trim();
                int slash = trimmed.lastIndexOf('/');
                String name = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
                nameClauses.add("(name eq \"" + name + "\")");
            }
            if (!nameClauses.isEmpty()) {
                clauses.add("(" + joinWithOr(nameClauses) + ")");
            }
        }
        if (!isBlank(targetRole)) {
            // 标签值大小写不敏感（客户端过滤也是），服务端过滤按两种大小写同时匹配，避免漏掉大写标签的实例
            String lowerRole = targetRole.toLowerCase(Locale.ROOT);
            String upperRole = targetRole.toUpperCase(Locale.ROOT);
            if (lowerRole.equals(upperRole)) {
                clauses.add("(labels.cpa-role eq \"" + lowerRole + "\")");
            } else {
                clauses.add("((labels.cpa-role eq \"" + lowerRole + "\") OR (labels.cpa-role eq \"" + upperRole + "\"))");
            }
        }
        if (clauses.isEmpty()) {
            return null;
        }
        return joinWithAnd(clauses);
    }

    /**
     * 带服务端过滤拉取 aggregated/instances；过滤表达式被 API 拒绝时回退为全量拉取 + 客户端过滤
     */
    private Map<String, List<JsonNode>> queryAggregatedInstances(GcpComputeClient client,
                                                                  String basePath,
                                                                  String filterClause) {
        if (isBlank(filterClause)) {
            return client.getAggregatedItems(basePath, "instances", MAX_PAGES);
        }
        String path = basePath + "?filter=" + GcpComputeClient.urlEncode(filterClause);
        try {
            return client.getAggregatedItems(path, "instances", MAX_PAGES);
        } catch (ProviderException ex) {
            if (!isInvalidFilterError(ex)) {
                throw ex;
            }
            log.warn("GCP aggregated/instances 服务端过滤被拒绝({})，回退为全量拉取后客户端过滤", ex.getProviderErrorCode());
            return client.getAggregatedItems(basePath, "instances", MAX_PAGES);
        }
    }

    private static boolean isInvalidFilterError(ProviderException ex) {
        return GcpComputeClient.matchesErrorCode(ex.getProviderErrorCode(),
                "INVALID_ARGUMENT", "HTTP_400", "invalid");
    }

    private static String joinWithOr(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (sb.length() > 0) {
                sb.append(" OR ");
            }
            sb.append(part);
        }
        return sb.toString();
    }

    private static String joinWithAnd(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (sb.length() > 0) {
                sb.append(" AND ");
            }
            sb.append(part);
        }
        return sb.toString();
    }

    @Override
    public VmInstance getInstance(CloudCredential credential, String regionId, String instanceId) {
        if (isBlank(instanceId)) {
            return null;
        }
        String trimmed = instanceId.trim();
        if (trimmed.contains("/")) {
            String[] parts = trimmed.split("/", 2);
            GcpComputeClient client = clientFactory.computeClient(credential);
            JsonNode row = client.getOrNull("/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                    + "/zones/" + GcpComputeClient.urlEncode(parts[0])
                    + "/instances/" + GcpComputeClient.urlEncode(parts[1]));
            return GcpModelMapper.toVmInstance(row, null);
        }
        VmFilter filter = new VmFilter();
        filter.setInstanceIds(Collections.singletonList(trimmed));
        List<VmInstance> list = listInstances(credential, regionId, filter);
        return list.isEmpty() ? null : list.get(0);
    }

    @Override
    public List<String> runInstances(CloudCredential credential, RunVmRequest request, String clientToken) {
        GcpComputeClient client = clientFactory.computeClient(credential);
        String projectId = client.getProjectId();
        String zoneId = request.getZoneId();
        if (isBlank(zoneId)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP 创建实例必须指定可用区 (zoneId)");
        }
        String regionId = isBlank(request.getRegionId()) ? GcpModelMapper.regionFromZone(zoneId) : request.getRegionId().trim();
        int count = Math.max(1, request.getCount());
        String tokenSeed = isBlank(clientToken) ? UUID.randomUUID().toString() : clientToken.trim();
        String tokenHash = HmacSigner.sha256Hex(tokenSeed.getBytes(StandardCharsets.UTF_8)).substring(0, 8);

        List<String> createdIds = new ArrayList<String>(count);
        try {
            for (int i = 0; i < count; i++) {
                String instanceName = buildInstanceName(request.getNamePrefix(), tokenHash, i + 1);
                String requestUuid = UUID.nameUUIDFromBytes((tokenSeed + "-" + i).getBytes(StandardCharsets.UTF_8)).toString();
                Map<String, Object> body = buildInsertInstanceBody(projectId, regionId, zoneId.trim(), instanceName, request);

                client.post("/projects/" + GcpComputeClient.urlEncode(projectId)
                        + "/zones/" + GcpComputeClient.urlEncode(zoneId.trim())
                        + "/instances?requestId=" + GcpComputeClient.urlEncode(requestUuid), body);
                createdIds.add(zoneId.trim() + "/" + instanceName);
            }
            return createdIds;
        } catch (RuntimeException ex) {
            // 批内中途失败时尽力清理已创建的同批 GCE 实例，防止产生孤儿计费实例
            for (String createdId : createdIds) {
                try {
                    // 回滚清理：同批刚创建的实例连同磁盘一起删除
                    deleteInstance(credential, regionId, createdId, true, true);
                } catch (Exception ignored) {
                    // best-effort rollback
                }
            }
            throw ex;
        }
    }

    @Override
    public void startInstance(CloudCredential credential, String regionId, String instanceId) {
        ZoneAndName zn = resolveZoneAndName(credential, regionId, instanceId);
        GcpComputeClient client = clientFactory.computeClient(credential);
        client.post("/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                + "/zones/" + GcpComputeClient.urlEncode(zn.zone)
                + "/instances/" + GcpComputeClient.urlEncode(zn.name) + "/start", null);
    }

    @Override
    public void stopInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        ZoneAndName zn = resolveZoneAndName(credential, regionId, instanceId);
        GcpComputeClient client = clientFactory.computeClient(credential);
        client.post("/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                + "/zones/" + GcpComputeClient.urlEncode(zn.zone)
                + "/instances/" + GcpComputeClient.urlEncode(zn.name) + "/stop", null);
    }

    @Override
    public void rebootInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        ZoneAndName zn = resolveZoneAndName(credential, regionId, instanceId);
        GcpComputeClient client = clientFactory.computeClient(credential);
        client.post("/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                + "/zones/" + GcpComputeClient.urlEncode(zn.zone)
                + "/instances/" + GcpComputeClient.urlEncode(zn.name) + "/reset", null);
    }

    @Override
    public void deleteInstance(CloudCredential credential, String regionId, String instanceId,
                               boolean releaseDisks, boolean force) {
        ZoneAndName zn = resolveZoneAndName(credential, regionId, instanceId);
        GcpComputeClient client = clientFactory.computeClient(credential);
        String instancePath = "/projects/" + GcpComputeClient.urlEncode(client.getProjectId())
                + "/zones/" + GcpComputeClient.urlEncode(zn.zone)
                + "/instances/" + GcpComputeClient.urlEncode(zn.name);
        if (!releaseDisks) {
            // 保留磁盘：先把实例磁盘的 autoDelete 置为 false，否则实例销毁时持久盘会被一并删除
            disableAutoDelete(client, instancePath);
        }
        // GCE 没有强制销毁的等价语义（删除接口本身即为强制）
        try {
            client.delete(instancePath);
        } catch (ProviderException ex) {
            if (GcpComputeClient.matchesErrorCode(ex.getProviderErrorCode(), "notFound", "HTTP_404")) {
                return;
            }
            throw ex;
        }
    }

    /**
     * 把实例上所有磁盘的 autoDelete 置为 false，使磁盘在实例销毁后保留
     */
    private void disableAutoDelete(GcpComputeClient client, String instancePath) {
        JsonNode row = client.getOrNull(instancePath);
        if (row == null) {
            return;
        }
        JsonNode disks = row.get("disks");
        if (disks == null || !disks.isArray() || disks.size() == 0) {
            return;
        }
        List<Map<String, Object>> patched = new ArrayList<Map<String, Object>>();
        for (JsonNode disk : disks) {
            if (disk == null) {
                continue;
            }
            String source = disk.path("source").asText("");
            if (source.isEmpty()) {
                source = disk.path("selfLink").asText("");
            }
            if (source.isEmpty()) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            entry.put("source", source);
            entry.put("autoDelete", Boolean.FALSE);
            patched.add(entry);
        }
        if (patched.isEmpty()) {
            return;
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("disks", patched);
        client.patch(instancePath, body);
    }

    // ---- 内部构造与辅助方法 ----

    Map<String, Object> buildInsertInstanceBody(String projectId,
                                                String regionId,
                                                String zoneId,
                                                String instanceName,
                                                RunVmRequest request) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", instanceName);
        body.put("machineType", "zones/" + zoneId + "/machineTypes/" + request.getInstanceType().trim());

        // 磁盘（系统盘 + 可选数据盘，统一 pd-balanced + autoDelete=true）
        List<Map<String, Object>> disks = new ArrayList<Map<String, Object>>();
        Map<String, Object> bootInit = new LinkedHashMap<String, Object>();
        bootInit.put("sourceImage", request.getImageId().trim());
        if (request.getSystemDiskGb() != null && request.getSystemDiskGb() > 0) {
            bootInit.put("diskSizeGb", String.valueOf(request.getSystemDiskGb()));
        }
        bootInit.put("diskType", "zones/" + zoneId + "/diskTypes/pd-balanced");

        Map<String, Object> bootDisk = new LinkedHashMap<String, Object>();
        bootDisk.put("boot", true);
        bootDisk.put("autoDelete", true);
        bootDisk.put("initializeParams", bootInit);
        disks.add(bootDisk);

        if (request.getDataDiskGb() != null && request.getDataDiskGb() > 0) {
            Map<String, Object> dataInit = new LinkedHashMap<String, Object>();
            dataInit.put("diskSizeGb", String.valueOf(request.getDataDiskGb()));
            dataInit.put("diskType", "zones/" + zoneId + "/diskTypes/pd-balanced");
            Map<String, Object> dataDisk = new LinkedHashMap<String, Object>();
            dataDisk.put("boot", false);
            dataDisk.put("autoDelete", true);
            dataDisk.put("deviceName", "data-disk");
            dataDisk.put("initializeParams", dataInit);
            disks.add(dataDisk);
        }
        body.put("disks", disks);

        // 网络接口（assignPublicIp=true 时挂载 ONE_TO_ONE_NAT）
        Map<String, Object> nic = new LinkedHashMap<String, Object>();
        if (!isBlank(request.getVpcId())) {
            nic.put("network", "projects/" + projectId + "/global/networks/" + request.getVpcId().trim());
        }
        if (!isBlank(request.getSubnetId())) {
            nic.put("subnetwork", "projects/" + projectId + "/regions/" + regionId + "/subnetworks/" + request.getSubnetId().trim());
        }
        if (request.isAssignPublicIp()) {
            Map<String, Object> nat = new LinkedHashMap<String, Object>();
            nat.put("name", "External NAT");
            nat.put("type", "ONE_TO_ONE_NAT");
            nic.put("accessConfigs", Collections.singletonList(nat));
        }
        body.put("networkInterfaces", Collections.singletonList(nic));

        // 网络标签（绑定安全组对应的防火墙规则）
        if (!isBlank(request.getSecurityGroupId())) {
            body.put("tags", Collections.singletonMap("items", Collections.singletonList(request.getSecurityGroupId().trim())));
        }

        // Metadata：GCE cloud-init user-data 需要明文 UTF-8（从 Base64 解码），keypair 模式补充 ssh-keys
        List<Map<String, String>> metaItems = new ArrayList<Map<String, String>>();
        if (!isBlank(request.getUserData())) {
            String rawCloudInit = decodeUserDataIfBase64(request.getUserData());
            metaItems.add(metaEntry("user-data", rawCloudInit));
        }
        CpaProperties.Bootstrap bs = properties.getBootstrap();
        boolean keypairRequested = !isBlank(request.getSshKeyPairName()) || "keypair".equalsIgnoreCase(bs.getSshMode());
        if (keypairRequested && !isBlank(bs.getSshPublicKey())) {
            String sshUser = isBlank(bs.getSshUser()) ? "cachecloud-open" : bs.getSshUser().trim();
            String singleLinePubKey = bs.getSshPublicKey().replace("\r", "").replace("\n", "").trim();
            metaItems.add(metaEntry("ssh-keys", sshUser + ":" + singleLinePubKey));
        }
        if (!metaItems.isEmpty()) {
            body.put("metadata", Collections.singletonMap("items", metaItems));
        }

        // Labels（清洗为合法 GCP label 键值）
        Map<String, String> labels = new LinkedHashMap<String, String>();
        if (request.getTags() != null) {
            for (Map.Entry<String, String> e : request.getTags().entrySet()) {
                String k = GcpModelMapper.normalizeLabelKey(e.getKey());
                if (k != null) {
                    labels.put(k, GcpModelMapper.normalizeLabelValue(e.getValue()));
                }
            }
        }
        if (!labels.isEmpty()) {
            body.put("labels", labels);
        }
        return body;
    }

    private void ensureFirewallRule(GcpComputeClient client,
                                    String fwName,
                                    String networkSelfLink,
                                    String targetTag,
                                    String protocol,
                                    List<String> ports,
                                    List<String> sourceRanges,
                                    String description) {
        String proj = GcpComputeClient.urlEncode(client.getProjectId());
        String fwPath = "/projects/" + proj + "/global/firewalls/" + GcpComputeClient.urlEncode(fwName);
        JsonNode existing = client.getOrNull(fwPath);

        Map<String, Object> allowedEntry = new LinkedHashMap<String, Object>();
        allowedEntry.put("IPProtocol", protocol);
        if (ports != null && !ports.isEmpty()) {
            allowedEntry.put("ports", ports);
        }

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", fwName);
        body.put("description", description);
        body.put("network", networkSelfLink);
        body.put("direction", "INGRESS");
        body.put("priority", 1000);
        body.put("sourceRanges", sourceRanges);
        body.put("targetTags", Collections.singletonList(targetTag));
        body.put("allowed", Collections.singletonList(allowedEntry));

        if (existing != null) {
            Set<String> currentRanges = new LinkedHashSet<String>();
            if (existing.has("sourceRanges") && existing.get("sourceRanges").isArray()) {
                for (JsonNode r : existing.get("sourceRanges")) {
                    currentRanges.add(r.asText(""));
                }
            }
            if (!currentRanges.containsAll(sourceRanges)) {
                currentRanges.addAll(sourceRanges);
                Map<String, Object> patchBody = new LinkedHashMap<String, Object>();
                patchBody.put("sourceRanges", new ArrayList<String>(currentRanges));
                patchBody.put("allowed", Collections.singletonList(allowedEntry));
                client.patch(fwPath, patchBody);
            }
            return;
        }

        try {
            client.post("/projects/" + proj + "/global/firewalls", body);
        } catch (ProviderException ex) {
            if (GcpComputeClient.matchesErrorCode(ex.getProviderErrorCode(), "alreadyExists", "HTTP_409")) {
                // 并发创建竞态 -> 先拉取既有规则并合并 sourceRanges，避免覆盖其他子网 CIDR
                JsonNode raced = client.getOrNull(fwPath);
                Set<String> mergedRanges = new LinkedHashSet<String>();
                if (raced != null && raced.has("sourceRanges") && raced.get("sourceRanges").isArray()) {
                    for (JsonNode r : raced.get("sourceRanges")) {
                        mergedRanges.add(r.asText(""));
                    }
                }
                if (!mergedRanges.containsAll(sourceRanges)) {
                    mergedRanges.addAll(sourceRanges);
                    Map<String, Object> patchBody = new LinkedHashMap<String, Object>();
                    patchBody.put("sourceRanges", new ArrayList<String>(mergedRanges));
                    patchBody.put("allowed", Collections.singletonList(allowedEntry));
                    client.patch(fwPath, patchBody);
                }
                return;
            }
            throw ex;
        }
    }

    private ZoneAndName resolveZoneAndName(CloudCredential credential, String regionId, String instanceId) {
        if (isBlank(instanceId)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "GCP 实例 ID 不能为空");
        }
        String trimmed = instanceId.trim();
        if (trimmed.contains("/")) {
            String[] parts = trimmed.split("/", 2);
            return new ZoneAndName(parts[0], parts[1]);
        }
        VmInstance found = getInstance(credential, regionId, trimmed);
        if (found == null || isBlank(found.getZoneId())) {
            throw new ProviderException(CODE, "notFound", "未找到 GCP 实例: " + trimmed);
        }
        return new ZoneAndName(found.getZoneId(), found.getName());
    }

    private List<String> resolveImageProjects() {
        String raw = properties.getProvider().getGcp().getImageProjects();
        List<String> projects = new ArrayList<String>();
        if (!isBlank(raw)) {
            for (String p : raw.split(",")) {
                if (!isBlank(p)) {
                    projects.add(p.trim());
                }
            }
        }
        if (projects.isEmpty()) {
            return Arrays.asList("ubuntu-os-cloud", "debian-cloud");
        }
        return projects;
    }

    static String decodeUserDataIfBase64(String userData) {
        String trimmed = userData.trim();
        if (trimmed.startsWith("#cloud-config") || trimmed.startsWith("#!")) {
            return trimmed;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(trimmed);
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return trimmed;
        }
    }

    static String buildInstanceName(String namePrefix, String tokenHash, int index) {
        String prefix = GcpModelMapper.sanitizeRfc1035Name(namePrefix, "cpa-vm");
        String suffix = "-" + tokenHash + "-" + index;
        int maxPrefix = 63 - suffix.length();
        if (prefix.length() > maxPrefix) {
            prefix = prefix.substring(0, maxPrefix).replaceAll("-+$", "");
        }
        return prefix + suffix;
    }

    private static List<String> cleanCidrs(List<String> cidrs) {
        if (cidrs == null || cidrs.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> out = new LinkedHashSet<String>();
        for (String c : cidrs) {
            if (!isBlank(c)) {
                out.add(c.trim());
            }
        }
        return new ArrayList<String>(out);
    }

    private static Map<String, String> metaEntry(String key, String value) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("key", key);
        m.put("value", value);
        return m;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static final class ZoneAndName {
        private final String zone;
        private final String name;

        private ZoneAndName(String zone, String name) {
            this.zone = zone;
            this.name = name;
        }
    }
}
