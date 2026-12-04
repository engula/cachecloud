package com.sohu.cache.cloud.provider.aliyun;

import com.aliyun.ecs20140526.models.AuthorizeSecurityGroupRequest;
import com.aliyun.ecs20140526.models.CreateSecurityGroupRequest;
import com.aliyun.ecs20140526.models.CreateSecurityGroupResponse;
import com.aliyun.ecs20140526.models.DeleteInstanceRequest;
import com.aliyun.ecs20140526.models.DeleteInstanceResponse;
import com.aliyun.ecs20140526.models.DescribeAvailableResourceRequest;
import com.aliyun.ecs20140526.models.DescribeAvailableResourceResponse;
import com.aliyun.ecs20140526.models.DescribeAvailableResourceResponseBody;
import com.aliyun.ecs20140526.models.DescribeImagesRequest;
import com.aliyun.ecs20140526.models.DescribeImagesResponse;
import com.aliyun.ecs20140526.models.DescribeImagesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesRequest;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesResponse;
import com.aliyun.ecs20140526.models.DescribeInstanceTypesResponseBody;
import com.aliyun.ecs20140526.models.DescribeInstancesRequest;
import com.aliyun.ecs20140526.models.DescribeInstancesResponse;
import com.aliyun.ecs20140526.models.DescribeInstancesResponseBody;
import com.aliyun.ecs20140526.models.DescribeKeyPairsRequest;
import com.aliyun.ecs20140526.models.DescribeKeyPairsResponse;
import com.aliyun.ecs20140526.models.DescribeKeyPairsResponseBody;
import com.aliyun.ecs20140526.models.DescribeRegionsRequest;
import com.aliyun.ecs20140526.models.DescribeRegionsResponse;
import com.aliyun.ecs20140526.models.DescribeRegionsResponseBody;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupAttributeRequest;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupAttributeResponse;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupAttributeResponseBody;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupsRequest;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupsResponse;
import com.aliyun.ecs20140526.models.DescribeSecurityGroupsResponseBody;
import com.aliyun.ecs20140526.models.DescribeZonesRequest;
import com.aliyun.ecs20140526.models.DescribeZonesResponse;
import com.aliyun.ecs20140526.models.DescribeZonesResponseBody;
import com.aliyun.ecs20140526.models.ImportKeyPairRequest;
import com.aliyun.ecs20140526.models.ImportKeyPairResponse;
import com.aliyun.ecs20140526.models.RebootInstanceRequest;
import com.aliyun.ecs20140526.models.RunInstancesRequest;
import com.aliyun.ecs20140526.models.RunInstancesResponse;
import com.aliyun.ecs20140526.models.StartInstanceRequest;
import com.aliyun.ecs20140526.models.StopInstanceRequest;
import com.aliyun.sts20150401.models.GetCallerIdentityResponse;
import com.aliyun.tea.TeaException;
import com.aliyun.tea.TeaModel;
import com.aliyun.tea.TeaPair;
import com.aliyun.tea.TeaConverter;
import com.aliyun.teaopenapi.models.OpenApiRequest;
import com.aliyun.teaopenapi.models.Params;
import com.aliyun.teautil.models.RuntimeOptions;
import com.aliyun.tea.TeaUnretryableException;
import com.aliyun.vpc20160428.models.CreateVSwitchRequest;
import com.aliyun.vpc20160428.models.CreateVSwitchResponse;
import com.aliyun.vpc20160428.models.CreateVpcRequest;
import com.aliyun.vpc20160428.models.CreateVpcResponse;
import com.aliyun.vpc20160428.models.DeleteVSwitchRequest;
import com.aliyun.vpc20160428.models.DeleteVpcRequest;
import com.aliyun.vpc20160428.models.DescribeVSwitchesRequest;
import com.aliyun.vpc20160428.models.DescribeVSwitchesResponse;
import com.aliyun.vpc20160428.models.DescribeVSwitchesResponseBody;
import com.aliyun.vpc20160428.models.DescribeVpcsRequest;
import com.aliyun.vpc20160428.models.DescribeVpcsResponse;
import com.aliyun.vpc20160428.models.DescribeVpcsResponseBody;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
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
import com.sohu.cache.cloud.vm.SshKeyPairService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.SecureRandom;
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

/**
 * 阿里云 ECS/VPC/STS 云厂商实现（§3.8, §3.10, §3.14, §3.17）：
 * 所有 SDK 调用统一经 invoke() 将 TeaException 映射为 ProviderException（含限流识别）。
 */
@Component("aliyunCloudProvider")
public class AliyunCloudProvider implements CloudProvider {

    public static final String CODE = "aliyun";
    private static final Logger log = LoggerFactory.getLogger(AliyunCloudProvider.class);

    private static final int INSTANCE_TYPE_BATCH_SIZE = 100;
    private static final int INSTANCE_FILTER_BATCH_SIZE = 100;
    private static final int MAX_SPEC_PAGES = 20;
    /** 镜像目录默认分页上限（单页 100 条） */
    private static final int MAX_IMAGE_PAGES = 20;
    /** 镜像目录单页条数 */
    private static final int IMAGE_PAGE_SIZE = 100;
    /** 安全组 / 密钥对查找单页条数 */
    private static final int LOOKUP_PAGE_SIZE = 50;
    private static final int MAX_LIST_PAGES = 50;
    private static final int DEFAULT_PUBLIC_BANDWIDTH_MBPS = 5;

    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String SPECIALS = "!@#%^&*_-+=";
    private static final String ALL_PASSWORD_CHARS = UPPER + LOWER + DIGITS + SPECIALS;

    private static final Set<String> HARD_AUTH_ERROR_PREFIXES = new HashSet<String>(Arrays.asList(
            "InvalidAccessKeyId",
            "SignatureDoesNotMatch",
            "InvalidSecurityToken",
            "SecurityToken.Expired",
            "IncompleteSignature"
    ));

    private static final Set<String> STS_POLICY_FALLBACK_CODES = new HashSet<String>(Arrays.asList(
            "NoPermission",
            "Forbidden.RAM",
            "Forbidden.NoPermission"
    ));

    private final AliyunClientFactory clientFactory;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SecureRandom secureRandom = new SecureRandom();
    /** 镜像目录分页上限（可配置，达到上限时告警而不是静默截断） */
    private final int maxImagePages;

    @Autowired
    public AliyunCloudProvider(AliyunClientFactory clientFactory) {
        this(clientFactory, MAX_IMAGE_PAGES);
    }

    AliyunCloudProvider(AliyunClientFactory clientFactory, int maxImagePages) {
        this.clientFactory = clientFactory;
        this.maxImagePages = maxImagePages > 0 ? maxImagePages : MAX_IMAGE_PAGES;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String displayName() {
        return "阿里云 (Alibaba Cloud)";
    }

    // ---- 凭证校验与元数据 ----

    @Override
    public CallerIdentity verifyCredential(CloudCredential credential) {
        try {
            return invoke(() -> {
                GetCallerIdentityResponse resp = clientFactory.stsClient(credential).getCallerIdentity();
                return AliyunModelMapper.toCallerIdentity(resp == null ? null : resp.getBody());
            });
        } catch (ProviderException stsEx) {
            if (isHardAuthFailure(stsEx.getProviderErrorCode())) {
                throw stsEx;
            }
            log.warn("阿里云 STS GetCallerIdentity 调用失败({})，尝试回退 DescribeRegions 校验凭证",
                    stsEx.getProviderErrorCode());
            try {
                invoke(() -> clientFactory.ecsClient(credential, AliyunClientFactory.DEFAULT_REGION)
                        .describeRegions(new DescribeRegionsRequest()));
                return new CallerIdentity(null, null, null);
            } catch (ProviderException fallbackEx) {
                throw stsEx;
            }
        }
    }

    @Override
    public List<Region> listRegions(CloudCredential credential) {
        return invoke(() -> {
            DescribeRegionsResponse resp = clientFactory.ecsClient(credential, AliyunClientFactory.DEFAULT_REGION)
                    .describeRegions(new DescribeRegionsRequest());
            List<Region> result = new ArrayList<Region>();
            if (resp != null && resp.getBody() != null
                    && resp.getBody().getRegions() != null
                    && resp.getBody().getRegions().getRegion() != null) {
                for (DescribeRegionsResponseBody.DescribeRegionsResponseBodyRegionsRegion r
                        : resp.getBody().getRegions().getRegion()) {
                    Region mapped = AliyunModelMapper.toRegion(r);
                    if (mapped != null) {
                        result.add(mapped);
                    }
                }
            }
            return result;
        });
    }

    @Override
    public List<Zone> listZones(CloudCredential credential, String regionId) {
        return invoke(() -> {
            DescribeZonesRequest req = new DescribeZonesRequest().setRegionId(regionId);
            DescribeZonesResponse resp = clientFactory.ecsClient(credential, regionId).describeZones(req);
            List<Zone> result = new ArrayList<Zone>();
            if (resp != null && resp.getBody() != null
                    && resp.getBody().getZones() != null
                    && resp.getBody().getZones().getZone() != null) {
                for (DescribeZonesResponseBody.DescribeZonesResponseBodyZonesZone z
                        : resp.getBody().getZones().getZone()) {
                    Zone mapped = AliyunModelMapper.toZone(regionId, z);
                    if (mapped != null) {
                        result.add(mapped);
                    }
                }
            }
            return result;
        });
    }

    @Override
    public List<InstanceSpec> listInstanceSpecs(CloudCredential credential, String regionId, String zoneId) {
        return invoke(() -> {
            com.aliyun.ecs20140526.Client ecs = clientFactory.ecsClient(credential, regionId);
            List<InstanceSpec> result = new ArrayList<InstanceSpec>();
            if (!isBlank(zoneId)) {
                List<String> availableTypes = queryZoneAvailableInstanceTypes(ecs, regionId, zoneId.trim());
                if (availableTypes.isEmpty()) {
                    return result;
                }
                for (int i = 0; i < availableTypes.size(); i += INSTANCE_TYPE_BATCH_SIZE) {
                    List<String> batch = availableTypes.subList(i, Math.min(availableTypes.size(), i + INSTANCE_TYPE_BATCH_SIZE));
                    DescribeInstanceTypesRequest req = new DescribeInstanceTypesRequest()
                            .setInstanceTypes(new ArrayList<String>(batch));
                    DescribeInstanceTypesResponse resp = ecs.describeInstanceTypes(req);
                    appendSpecs(resp, true, result);
                }
                return result;
            }

            String nextToken = null;
            for (int page = 0; page < MAX_SPEC_PAGES; page++) {
                DescribeInstanceTypesRequest req = new DescribeInstanceTypesRequest()
                        .setMaxResults((long) INSTANCE_TYPE_BATCH_SIZE);
                if (!isBlank(nextToken)) {
                    req.setNextToken(nextToken);
                }
                DescribeInstanceTypesResponse resp = ecs.describeInstanceTypes(req);
                appendSpecs(resp, true, result);
                nextToken = (resp != null && resp.getBody() != null) ? resp.getBody().getNextToken() : null;
                if (isBlank(nextToken)) {
                    break;
                }
            }
            return result;
        });
    }

    @Override
    public List<Image> listImages(CloudCredential credential, String regionId, String osType) {
        return invoke(() -> {
            com.aliyun.ecs20140526.Client ecs = clientFactory.ecsClient(credential, regionId);
            List<Image> result = new ArrayList<Image>();
            String filterOs = isBlank(osType) ? null : osType.trim().toLowerCase(Locale.ROOT);
            // 阿里云 DescribeImages 的 OSType 只接受 linux / windows：归一化词表里的 windows 直传，其余（含 ubuntu/centos/rocky/debian/alinux）统一按 linux 查询
            String apiOsType = "windows".equals(filterOs) ? "windows" : "linux";
            boolean hitCap = true;
            String ownerAlias = resolveImageOwnerAlias(credential);
            for (int page = 1; page <= maxImagePages; page++) {
                DescribeImagesRequest req = new DescribeImagesRequest()
                        .setRegionId(regionId)
                        .setOSType(apiOsType)
                        .setStatus("Available")
                        .setPageNumber(page)
                        .setPageSize(IMAGE_PAGE_SIZE);
                // 不下发 ImageOwnerAlias 时同时返回公共镜像与账号自建的私有镜像
                if (!isBlank(ownerAlias)) {
                    req.setImageOwnerAlias(ownerAlias);
                }
                DescribeImagesResponse resp = ecs.describeImages(req);
                List<DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage> rows =
                        (resp != null && resp.getBody() != null && resp.getBody().getImages() != null)
                                ? resp.getBody().getImages().getImage()
                                : null;
                if (rows == null || rows.isEmpty()) {
                    hitCap = false;
                    break;
                }
                for (DescribeImagesResponseBody.DescribeImagesResponseBodyImagesImage row : rows) {
                    Image img = AliyunModelMapper.toImage(row);
                    if (img == null) {
                        continue;
                    }
                    if (filterOs == null || filterOs.equalsIgnoreCase(img.getOsType())) {
                        result.add(img);
                    }
                }
                if (rows.size() < IMAGE_PAGE_SIZE) {
                    hitCap = false;
                    break;
                }
            }
            if (hitCap) {
                log.warn("阿里云 DescribeImages 分页达到上限({} 页)，镜像目录可能被截断", maxImagePages);
            }
            return result;
        });
    }

    /**
     * 镜像归属账号别名：取凭证扩展字段 {@code imageOwnerAlias}（凭证 extraJson），
     * 未配置时返回 null —— 此时不下发 {@code ImageOwnerAlias}，
     * DescribeImages 会同时返回公共镜像与账号自建的私有镜像（硬编码 "system" 会让私有镜像永远查不到）。
     */
    private static String resolveImageOwnerAlias(CloudCredential credential) {
        if (credential == null || credential.getExtra() == null) {
            return null;
        }
        Object alias = credential.getExtra().get("imageOwnerAlias");
        if (alias == null) {
            return null;
        }
        String value = String.valueOf(alias).trim();
        return value.isEmpty() ? null : value;
    }

    // ---- 网络 ----

    @Override
    public List<Vpc> listVpcs(CloudCredential credential, String regionId, Collection<String> vpcIds) {
        return invoke(() -> {
            com.aliyun.vpc20160428.Client vpcClient = clientFactory.vpcClient(credential, regionId);
            List<Vpc> result = new ArrayList<Vpc>();
            String joinedIds = (vpcIds == null || vpcIds.isEmpty()) ? null : joinNonBlank(vpcIds);
            boolean hitCap = true;
            for (int page = 1; page <= MAX_LIST_PAGES; page++) {
                DescribeVpcsRequest req = new DescribeVpcsRequest()
                        .setRegionId(regionId)
                        .setPageNumber(page)
                        .setPageSize(50);
                if (!isBlank(joinedIds)) {
                    req.setVpcId(joinedIds);
                }
                DescribeVpcsResponse resp = vpcClient.describeVpcs(req);
                List<DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcsVpc> rows =
                        (resp != null && resp.getBody() != null && resp.getBody().getVpcs() != null)
                                ? resp.getBody().getVpcs().getVpc()
                                : null;
                if (rows == null || rows.isEmpty()) {
                    hitCap = false;
                    break;
                }
                for (DescribeVpcsResponseBody.DescribeVpcsResponseBodyVpcsVpc row : rows) {
                    Vpc mapped = AliyunModelMapper.toVpc(row);
                    if (mapped != null) {
                        result.add(mapped);
                    }
                }
                if (rows.size() < 50) {
                    hitCap = false;
                    break;
                }
            }
            if (hitCap) {
                log.warn("阿里云 DescribeVpcs 分页达到上限({} 页)，VPC 列表可能被截断", MAX_LIST_PAGES);
            }
            return result;
        });
    }

    @Override
    public String createVpc(CloudCredential credential, String regionId, String name, String cidr, String description) {
        return invoke(() -> {
            CreateVpcRequest req = new CreateVpcRequest()
                    .setRegionId(regionId)
                    .setVpcName(name)
                    .setCidrBlock(cidr);
            if (!isBlank(description)) {
                req.setDescription(description.trim());
            }
            CreateVpcResponse resp = clientFactory.vpcClient(credential, regionId).createVpc(req);
            return resp != null && resp.getBody() != null ? resp.getBody().getVpcId() : null;
        });
    }

    @Override
    public void deleteVpc(CloudCredential credential, String regionId, String vpcId) {
        invoke(() -> {
            clientFactory.vpcClient(credential, regionId)
                    .deleteVpc(new DeleteVpcRequest().setRegionId(regionId).setVpcId(vpcId));
            return null;
        });
    }

    @Override
    public List<Subnet> listSubnets(CloudCredential credential, String regionId, String vpcId, String zoneId) {
        return invoke(() -> {
            com.aliyun.vpc20160428.Client vpcClient = clientFactory.vpcClient(credential, regionId);
            List<Subnet> result = new ArrayList<Subnet>();
            boolean hitCap = true;
            for (int page = 1; page <= MAX_LIST_PAGES; page++) {
                DescribeVSwitchesRequest req = new DescribeVSwitchesRequest()
                        .setRegionId(regionId)
                        .setPageNumber(page)
                        .setPageSize(50);
                if (!isBlank(vpcId)) {
                    req.setVpcId(vpcId.trim());
                }
                if (!isBlank(zoneId)) {
                    req.setZoneId(zoneId.trim());
                }
                DescribeVSwitchesResponse resp = vpcClient.describeVSwitches(req);
                List<DescribeVSwitchesResponseBody.DescribeVSwitchesResponseBodyVSwitchesVSwitch> rows =
                        (resp != null && resp.getBody() != null && resp.getBody().getVSwitches() != null)
                                ? resp.getBody().getVSwitches().getVSwitch()
                                : null;
                if (rows == null || rows.isEmpty()) {
                    hitCap = false;
                    break;
                }
                for (DescribeVSwitchesResponseBody.DescribeVSwitchesResponseBodyVSwitchesVSwitch row : rows) {
                    Subnet mapped = AliyunModelMapper.toSubnet(row);
                    if (mapped != null) {
                        result.add(mapped);
                    }
                }
                if (rows.size() < 50) {
                    hitCap = false;
                    break;
                }
            }
            if (hitCap) {
                log.warn("阿里云 DescribeVSwitches 分页达到上限({} 页)，子网列表可能被截断", MAX_LIST_PAGES);
            }
            return result;
        });
    }

    @Override
    public String createSubnet(CloudCredential credential, String regionId, String zoneId, String vpcId, String name, String cidr) {
        return invoke(() -> {
            CreateVSwitchRequest req = new CreateVSwitchRequest()
                    .setRegionId(regionId)
                    .setZoneId(zoneId)
                    .setVpcId(vpcId)
                    .setVSwitchName(name)
                    .setCidrBlock(cidr);
            CreateVSwitchResponse resp = clientFactory.vpcClient(credential, regionId).createVSwitch(req);
            return resp != null && resp.getBody() != null ? resp.getBody().getVSwitchId() : null;
        });
    }

    @Override
    public void deleteSubnet(CloudCredential credential, String regionId, String subnetId) {
        invoke(() -> {
            clientFactory.vpcClient(credential, regionId)
                    .deleteVSwitch(new DeleteVSwitchRequest().setRegionId(regionId).setVSwitchId(subnetId));
            return null;
        });
    }

    @Override
    public String ensureSecurityGroup(CloudCredential credential, String regionId, String vpcId, SecurityGroupSpec spec) {
        // 安全组按 VPC 维度隔离：缺少 vpcId 时无法限定查找范围，可能误用其它 VPC 的同名安全组，直接拒绝
        if (isBlank(vpcId)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云安全组必须指定 vpcId");
        }
        return invoke(() -> {
            com.aliyun.ecs20140526.Client ecs = clientFactory.ecsClient(credential, regionId);
            String sgName = (spec == null || isBlank(spec.getName())) ? "cachecloud-redis-sg" : spec.getName().trim();

            String sgId = findSecurityGroupByName(ecs, regionId, vpcId.trim(), sgName);
            if (isBlank(sgId)) {
                CreateSecurityGroupResponse created = ecs.createSecurityGroup(new CreateSecurityGroupRequest()
                        .setRegionId(regionId)
                        .setVpcId(vpcId)
                        .setSecurityGroupName(sgName)
                        .setDescription("CacheCloud Redis 托管默认安全组"));
                sgId = created != null && created.getBody() != null ? created.getBody().getSecurityGroupId() : null;
            }
            if (isBlank(sgId)) {
                throw new ProviderException(CODE, "SecurityGroupCreateFailed", "未能获取或创建安全组 ID");
            }

            Set<String> existingRules = loadExistingIngressRules(ecs, regionId, sgId);
            if (spec != null) {
                if (spec.getSshCidrs() != null) {
                    for (String cidr : spec.getSshCidrs()) {
                        authorizeIfMissing(ecs, regionId, sgId, "tcp", "22/22", cidr, "CacheCloud SSH", existingRules);
                    }
                }
                if (spec.getRedisCidrs() != null) {
                    for (String cidr : spec.getRedisCidrs()) {
                        authorizeIfMissing(ecs, regionId, sgId, "tcp", "6379/65535", cidr, "CacheCloud Redis", existingRules);
                    }
                }
                if (spec.getIntraCidrs() != null) {
                    // 每个子网一条「放通全部」规则：多子网部署时缺一条副本就无法与主节点通信
                    for (String cidr : spec.getIntraCidrs()) {
                        authorizeIfMissing(ecs, regionId, sgId, "all", "-1/-1", cidr, "CacheCloud Intra-Subnet", existingRules);
                    }
                }
            }
            return sgId;
        });
    }

    @Override
    public SshKeyPairRef ensureSshKeyPair(CloudCredential credential, String regionId, String keyPairName, String publicKeyBody) {
        if (isBlank(keyPairName) || isBlank(publicKeyBody)) {
            throw new CpaException(ErrorCode.INVALID_PARAM, "阿里云 SSH 密钥对名称与公钥内容不能为空");
        }
        return invoke(() -> {
            com.aliyun.ecs20140526.Client ecs = clientFactory.ecsClient(credential, regionId);
            String trimmedName = keyPairName.trim();
            String trimmedPub = publicKeyBody.trim();
            String sha256Hex = SshKeyPairService.publicKeyFingerprint(trimmedPub);
            String md5Hex = sshPublicKeyMd5Hex(trimmedPub);

            DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair existing =
                    findKeyPairByName(ecs, regionId, trimmedName);
            if (existing != null) {
                if (fingerprintMatches(existing.getKeyPairFingerPrint(), md5Hex, sha256Hex)) {
                    return new SshKeyPairRef(existing.getKeyPairName(),
                            !isBlank(existing.getKeyPairFingerPrint()) ? existing.getKeyPairFingerPrint() : sha256Hex,
                            false);
                }
                // 同名密钥对内容不同：严禁覆盖或删除，自动派生带 8 位指纹后缀的新名称（§3.17）
                String suffix = sha256Hex.length() >= 8 ? sha256Hex.substring(0, 8) : sha256Hex;
                String versionedName = trimmedName + "-" + suffix;
                DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair versioned =
                        findKeyPairByName(ecs, regionId, versionedName);
                if (versioned != null) {
                    return new SshKeyPairRef(versioned.getKeyPairName(),
                            !isBlank(versioned.getKeyPairFingerPrint()) ? versioned.getKeyPairFingerPrint() : sha256Hex,
                            false);
                }
                return importKeyPair(ecs, regionId, versionedName, trimmedPub, sha256Hex);
            }
            return importKeyPair(ecs, regionId, trimmedName, trimmedPub, sha256Hex);
        });
    }

    // ---- 云主机生命周期 ----

    @Override
    public List<VmInstance> listInstances(CloudCredential credential, String regionId, VmFilter filter) {
        return invoke(() -> {
            com.aliyun.ecs20140526.Client ecs = clientFactory.ecsClient(credential, regionId);
            List<String> instanceIds = filter == null || filter.getInstanceIds() == null
                    ? Collections.<String>emptyList()
                    : new ArrayList<String>(filter.getInstanceIds());
            List<String> privateIps = filter == null || filter.getPrivateIps() == null
                    ? Collections.<String>emptyList()
                    : new ArrayList<String>(filter.getPrivateIps());

            // 阿里云 DescribeInstances 对 InstanceIds / PrivateIpAddresses 单次最多接受 100 个：
            // 两个维度各自独立分批（每次请求只带一个维度），避免把未分批的兄弟维度一起塞进请求导致超限被拒
            Map<String, VmInstance> merged = new LinkedHashMap<String, VmInstance>();
            if (instanceIds.isEmpty() && privateIps.isEmpty()) {
                queryInstancesBatch(ecs, regionId, filter, null, null, merged);
            } else {
                for (List<String> idChunk : chunkList(instanceIds, INSTANCE_FILTER_BATCH_SIZE)) {
                    queryInstancesBatch(ecs, regionId, filter, idChunk, null, merged);
                }
                for (List<String> ipChunk : chunkList(privateIps, INSTANCE_FILTER_BATCH_SIZE)) {
                    queryInstancesBatch(ecs, regionId, filter, null, ipChunk, merged);
                }
            }
            return new ArrayList<VmInstance>(merged.values());
        });
    }

    private void queryInstancesBatch(com.aliyun.ecs20140526.Client ecs,
                                     String regionId,
                                     VmFilter filter,
                                     List<String> instanceIds,
                                     List<String> privateIps,
                                     Map<String, VmInstance> out) throws Exception {
        String roleFilter = (filter == null || isBlank(filter.getPlacementRole()))
                ? null
                : filter.getPlacementRole().trim().toUpperCase(Locale.ROOT);
        boolean hitCap = true;
        for (int page = 1; page <= MAX_LIST_PAGES; page++) {
            DescribeInstancesRequest req = new DescribeInstancesRequest()
                    .setRegionId(regionId)
                    .setPageNumber(page)
                    .setPageSize(100);
            if (filter != null) {
                if (!isBlank(filter.getVpcId())) {
                    req.setVpcId(filter.getVpcId().trim());
                }
                if (!isBlank(filter.getSubnetId())) {
                    req.setVSwitchId(filter.getSubnetId().trim());
                }
                if (!isBlank(filter.getZoneId())) {
                    req.setZoneId(filter.getZoneId().trim());
                }
            }
            if (instanceIds != null && !instanceIds.isEmpty()) {
                req.setInstanceIds(toJsonArray(instanceIds));
            }
            if (privateIps != null && !privateIps.isEmpty()) {
                req.setPrivateIpAddresses(toJsonArray(privateIps));
            }
            DescribeInstancesResponse resp = ecs.describeInstances(req);
            List<DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance> rows =
                    (resp != null && resp.getBody() != null && resp.getBody().getInstances() != null)
                            ? resp.getBody().getInstances().getInstance()
                            : null;
            if (rows == null || rows.isEmpty()) {
                hitCap = false;
                break;
            }
            for (DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesInstance row : rows) {
                VmInstance vm = AliyunModelMapper.toVmInstance(row, filter == null ? null : filter.getAction());
                if (vm != null && !isBlank(vm.getInstanceId())
                        && (roleFilter == null || roleFilter.equalsIgnoreCase(vm.getPlacementRole()))) {
                    out.put(vm.getInstanceId(), vm);
                }
            }
            if (rows.size() < 100) {
                hitCap = false;
                break;
            }
        }
        if (hitCap) {
            log.warn("阿里云 DescribeInstances 分页达到上限({} 页)，实例列表可能被截断", MAX_LIST_PAGES);
        }
    }

    @Override
    public VmInstance getInstance(CloudCredential credential, String regionId, String instanceId) {
        if (isBlank(instanceId)) {
            return null;
        }
        VmFilter filter = new VmFilter();
        filter.setInstanceIds(Collections.singletonList(instanceId.trim()));
        List<VmInstance> list = listInstances(credential, regionId, filter);
        return list.isEmpty() ? null : list.get(0);
    }

    @Override
    public List<String> runInstances(CloudCredential credential, RunVmRequest request, String clientToken) {
        return invoke(() -> {
            com.aliyun.ecs20140526.Client ecs = clientFactory.ecsClient(credential, request.getRegionId());
            RunInstancesRequest sdkReq = buildRunInstancesRequest(request, clientToken);
            RunInstancesResponse resp = ecs.runInstances(sdkReq);
            if (resp == null || resp.getBody() == null
                    || resp.getBody().getInstanceIdSets() == null
                    || resp.getBody().getInstanceIdSets().getInstanceIdSet() == null) {
                return Collections.emptyList();
            }
            return new ArrayList<String>(resp.getBody().getInstanceIdSets().getInstanceIdSet());
        });
    }

    @Override
    public void startInstance(CloudCredential credential, String regionId, String instanceId) {
        invoke(() -> {
            clientFactory.ecsClient(credential, regionId)
                    .startInstance(new StartInstanceRequest().setInstanceId(instanceId));
            return null;
        });
    }

    @Override
    public void stopInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        invoke(() -> {
            clientFactory.ecsClient(credential, regionId)
                    .stopInstance(new StopInstanceRequest()
                            .setInstanceId(instanceId)
                            .setForceStop(force)
                            .setStoppedMode("StopCharging"));
            return null;
        });
    }

    @Override
    public void rebootInstance(CloudCredential credential, String regionId, String instanceId, boolean force) {
        invoke(() -> {
            clientFactory.ecsClient(credential, regionId)
                    .rebootInstance(new RebootInstanceRequest()
                            .setInstanceId(instanceId)
                            .setForceStop(force));
            return null;
        });
    }

    @Override
    public void deleteInstance(CloudCredential credential, String regionId, String instanceId,
                               boolean releaseDisks, boolean force) {
        invoke(() -> {
            com.aliyun.ecs20140526.Client ecs = clientFactory.ecsClient(credential, regionId);
            if (releaseDisks) {
                // 常规路径：删除实例并释放系统盘与数据盘（DeleteWithDisks 默认即 true）
                ecs.deleteInstance(new DeleteInstanceRequest()
                        .setInstanceId(instanceId)
                        .setForce(force));
                return null;
            }
            // 保留磁盘：SDK 的 DeleteInstanceRequest 没有暴露 DeleteWithDisks，按 OpenAPI RPC 规范手工下发
            deleteInstanceKeepingDisks(ecs, instanceId, force);
            return null;
        });
    }

    /**
     * 删除实例但保留云盘
     *
     * <p>当前 ecs20140526 SDK 的 {@code DeleteInstanceRequest} 模型没有暴露 {@code DeleteWithDisks} 参数，
     * 因此这里完全复用 SDK 生成代码的调用方式（{@code callApi(Params, OpenApiRequest, RuntimeOptions)}），
     * 只在查询参数里额外带上 {@code DeleteWithDisks=false}。</p>
     */
    private void deleteInstanceKeepingDisks(com.aliyun.ecs20140526.Client ecs,
                                            String instanceId,
                                            boolean force) throws Exception {
        Map<String, Object> query = new LinkedHashMap<String, Object>();
        query.put("InstanceId", instanceId);
        query.put("Force", force);
        query.put("DeleteWithDisks", Boolean.FALSE);

        OpenApiRequest openApiRequest = OpenApiRequest.build(
                TeaConverter.buildMap(new TeaPair("query", com.aliyun.openapiutil.Client.query(query))));
        Params params = Params.build(TeaConverter.buildMap(
                new TeaPair("action", "DeleteInstance"),
                new TeaPair("version", "2014-05-26"),
                new TeaPair("protocol", "HTTPS"),
                new TeaPair("pathname", "/"),
                new TeaPair("method", "POST"),
                new TeaPair("authType", "AK"),
                new TeaPair("style", "RPC"),
                new TeaPair("reqBodyType", "formData"),
                new TeaPair("bodyType", "json")));

        Map<String, ?> result = ecs.callApi(params, openApiRequest, new RuntimeOptions());
        if (result != null) {
            TeaModel.toModel(result, new DeleteInstanceResponse());
        }
    }

    // ---- 内部构造与工具方法 ----

    RunInstancesRequest buildRunInstancesRequest(RunVmRequest request, String clientToken) {
        int amount = Math.max(1, request.getCount());
        String chargeType = isBlank(request.getChargeType()) ? "PostPaid" : request.getChargeType().trim();
        String baseName = isBlank(request.getNamePrefix()) ? "cpa-vm" : trimTrailingDash(request.getNamePrefix().trim());
        boolean uniqueSuffix = amount > 1;
        String safeHostName = sanitizeHostName(baseName, uniqueSuffix);

        RunInstancesRequest sdkReq = new RunInstancesRequest()
                .setRegionId(request.getRegionId())
                .setZoneId(request.getZoneId())
                .setVSwitchId(request.getSubnetId())
                .setSecurityGroupId(request.getSecurityGroupId())
                .setInstanceType(request.getInstanceType())
                .setImageId(request.getImageId())
                .setInstanceChargeType(chargeType)
                .setAmount(amount)
                .setInstanceName(baseName)
                .setHostName(safeHostName)
                .setUniqueSuffix(uniqueSuffix);

        if (!isBlank(clientToken)) {
            sdkReq.setClientToken(clientToken.trim());
        }

        if (request.getSystemDiskGb() != null && request.getSystemDiskGb() > 0) {
            sdkReq.setSystemDisk(new RunInstancesRequest.RunInstancesRequestSystemDisk()
                    .setSize(String.valueOf(request.getSystemDiskGb())));
        }

        if (request.getDataDiskGb() != null && request.getDataDiskGb() > 0) {
            RunInstancesRequest.RunInstancesRequestDataDisk dataDisk =
                    new RunInstancesRequest.RunInstancesRequestDataDisk()
                            .setSize(request.getDataDiskGb())
                            .setDeleteWithInstance(true);
            sdkReq.setDataDisk(Collections.singletonList(dataDisk));
        }

        if (request.isAssignPublicIp()) {
            sdkReq.setInternetChargeType("PayByTraffic");
            sdkReq.setInternetMaxBandwidthOut(DEFAULT_PUBLIC_BANDWIDTH_MBPS);
        }

        if (!isBlank(request.getUserData())) {
            sdkReq.setUserData(request.getUserData());
        }

        // 阿里云显式凭据规则（§3.17 / M5.5）：有已绑定密钥对则传 KeyPairName；否则生成一次性的 24 位随机复杂密码并在调用后即刻丢弃
        if (!isBlank(request.getSshKeyPairName())) {
            sdkReq.setKeyPairName(request.getSshKeyPairName().trim());
        } else {
            sdkReq.setPassword(generateEphemeralComplexPassword());
        }

        if (request.getTags() != null && !request.getTags().isEmpty()) {
            List<RunInstancesRequest.RunInstancesRequestTag> sdkTags =
                    new ArrayList<RunInstancesRequest.RunInstancesRequestTag>(request.getTags().size());
            for (Map.Entry<String, String> entry : request.getTags().entrySet()) {
                if (!isBlank(entry.getKey())) {
                    sdkTags.add(new RunInstancesRequest.RunInstancesRequestTag()
                            .setKey(entry.getKey().trim())
                            .setValue(entry.getValue() == null ? "" : entry.getValue()));
                }
            }
            if (!sdkTags.isEmpty()) {
                sdkReq.setTag(sdkTags);
            }
        }
        return sdkReq;
    }

    /**
     * 生成满足阿里云复杂度要求（大/小写字母、数字、特殊字符且长度 24）的一次性随机密码，绝不落库或打印日志
     */
    String generateEphemeralComplexPassword() {
        char[] chars = new char[24];
        chars[0] = UPPER.charAt(secureRandom.nextInt(UPPER.length()));
        chars[1] = LOWER.charAt(secureRandom.nextInt(LOWER.length()));
        chars[2] = DIGITS.charAt(secureRandom.nextInt(DIGITS.length()));
        chars[3] = SPECIALS.charAt(secureRandom.nextInt(SPECIALS.length()));
        for (int i = 4; i < chars.length; i++) {
            chars[i] = ALL_PASSWORD_CHARS.charAt(secureRandom.nextInt(ALL_PASSWORD_CHARS.length()));
        }
        // Fisher-Yates 洗牌避免固定前四位模式
        for (int i = chars.length - 1; i > 0; i--) {
            int j = secureRandom.nextInt(i + 1);
            char tmp = chars[i];
            chars[i] = chars[j];
            chars[j] = tmp;
        }
        return new String(chars);
    }

    private List<String> queryZoneAvailableInstanceTypes(com.aliyun.ecs20140526.Client ecs,
                                                         String regionId,
                                                         String zoneId) throws Exception {
        DescribeAvailableResourceRequest req = new DescribeAvailableResourceRequest()
                .setRegionId(regionId)
                .setZoneId(zoneId)
                .setDestinationResource("InstanceType")
                .setInstanceChargeType("PostPaid");
        DescribeAvailableResourceResponse resp = ecs.describeAvailableResource(req);
        Set<String> types = new LinkedHashSet<String>();
        if (resp == null || resp.getBody() == null
                || resp.getBody().getAvailableZones() == null
                || resp.getBody().getAvailableZones().getAvailableZone() == null) {
            return Collections.emptyList();
        }
        for (DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZone az
                : resp.getBody().getAvailableZones().getAvailableZone()) {
            if (az == null || az.getAvailableResources() == null
                    || az.getAvailableResources().getAvailableResource() == null) {
                continue;
            }
            for (DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZoneAvailableResourcesAvailableResource res
                    : az.getAvailableResources().getAvailableResource()) {
                if (res == null || res.getSupportedResources() == null
                        || res.getSupportedResources().getSupportedResource() == null) {
                    continue;
                }
                for (DescribeAvailableResourceResponseBody.DescribeAvailableResourceResponseBodyAvailableZonesAvailableZoneAvailableResourcesAvailableResourceSupportedResourcesSupportedResource sr
                        : res.getSupportedResources().getSupportedResource()) {
                    if (sr == null || isBlank(sr.getValue())) {
                        continue;
                    }
                    boolean available = "Available".equalsIgnoreCase(sr.getStatus());
                    boolean inStock = isBlank(sr.getStatusCategory()) || "WithStock".equalsIgnoreCase(sr.getStatusCategory());
                    if (available && inStock) {
                        types.add(sr.getValue().trim());
                    }
                }
            }
        }
        return new ArrayList<String>(types);
    }

    private static void appendSpecs(DescribeInstanceTypesResponse resp,
                                    boolean availableInZone,
                                    List<InstanceSpec> out) {
        if (resp == null || resp.getBody() == null
                || resp.getBody().getInstanceTypes() == null
                || resp.getBody().getInstanceTypes().getInstanceType() == null) {
            return;
        }
        for (DescribeInstanceTypesResponseBody.DescribeInstanceTypesResponseBodyInstanceTypesInstanceType row
                : resp.getBody().getInstanceTypes().getInstanceType()) {
            InstanceSpec spec = AliyunModelMapper.toInstanceSpec(row, availableInZone);
            if (spec != null) {
                out.add(spec);
            }
        }
    }

    private String findSecurityGroupByName(com.aliyun.ecs20140526.Client ecs,
                                           String regionId,
                                           String vpcId,
                                           String sgName) throws Exception {
        // 安全组/密钥对均需扫描全部页面：只看第一页会「找不到」已存在的同名对象，进而创建重复资源
        for (int page = 1; page <= MAX_LIST_PAGES; page++) {
            DescribeSecurityGroupsRequest req = new DescribeSecurityGroupsRequest()
                    .setRegionId(regionId)
                    .setVpcId(vpcId)
                    .setSecurityGroupName(sgName)
                    .setPageNumber(page)
                    .setPageSize(LOOKUP_PAGE_SIZE);
            DescribeSecurityGroupsResponse resp = ecs.describeSecurityGroups(req);
            List<DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroupsSecurityGroup> rows =
                    (resp != null && resp.getBody() != null && resp.getBody().getSecurityGroups() != null)
                            ? resp.getBody().getSecurityGroups().getSecurityGroup()
                            : null;
            if (rows == null || rows.isEmpty()) {
                return null;
            }
            for (DescribeSecurityGroupsResponseBody.DescribeSecurityGroupsResponseBodySecurityGroupsSecurityGroup sg
                    : rows) {
                if (sg != null && sgName.equals(sg.getSecurityGroupName())) {
                    return sg.getSecurityGroupId();
                }
            }
            if (rows.size() < LOOKUP_PAGE_SIZE) {
                return null;
            }
        }
        log.warn("阿里云 DescribeSecurityGroups 分页达到上限({} 页)，安全组 {} 的查找结果可能不完整", MAX_LIST_PAGES, sgName);
        return null;
    }

    private Set<String> loadExistingIngressRules(com.aliyun.ecs20140526.Client ecs,
                                                 String regionId,
                                                 String sgId) throws Exception {
        Set<String> keys = new HashSet<String>();
        DescribeSecurityGroupAttributeResponse resp = ecs.describeSecurityGroupAttribute(
                new DescribeSecurityGroupAttributeRequest()
                        .setRegionId(regionId)
                        .setSecurityGroupId(sgId)
                        .setDirection("ingress"));
        if (resp == null || resp.getBody() == null
                || resp.getBody().getPermissions() == null
                || resp.getBody().getPermissions().getPermission() == null) {
            return keys;
        }
        for (DescribeSecurityGroupAttributeResponseBody.DescribeSecurityGroupAttributeResponseBodyPermissionsPermission p
                : resp.getBody().getPermissions().getPermission()) {
            if (p != null && (isBlank(p.getPolicy()) || "Accept".equalsIgnoreCase(p.getPolicy()))) {
                keys.add(ruleKey(p.getIpProtocol(), p.getPortRange(), p.getSourceCidrIp()));
            }
        }
        return keys;
    }

    private void authorizeIfMissing(com.aliyun.ecs20140526.Client ecs,
                                    String regionId,
                                    String sgId,
                                    String protocol,
                                    String portRange,
                                    String cidr,
                                    String description,
                                    Set<String> existingRules) throws Exception {
        if (isBlank(cidr)) {
            return;
        }
        String trimmedCidr = cidr.trim();
        String key = ruleKey(protocol, portRange, trimmedCidr);
        if (existingRules.contains(key)) {
            return;
        }
        ecs.authorizeSecurityGroup(new AuthorizeSecurityGroupRequest()
                .setRegionId(regionId)
                .setSecurityGroupId(sgId)
                .setIpProtocol(protocol)
                .setPortRange(portRange)
                .setSourceCidrIp(trimmedCidr)
                .setPolicy("accept")
                .setPriority("1")
                .setDescription(description));
        existingRules.add(key);
    }

    private DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair findKeyPairByName(
            com.aliyun.ecs20140526.Client ecs, String regionId, String keyPairName) throws Exception {
        for (int page = 1; page <= MAX_LIST_PAGES; page++) {
            DescribeKeyPairsRequest req = new DescribeKeyPairsRequest()
                    .setRegionId(regionId)
                    .setKeyPairName(keyPairName)
                    .setPageNumber(page)
                    .setPageSize(LOOKUP_PAGE_SIZE);
            DescribeKeyPairsResponse resp = ecs.describeKeyPairs(req);
            List<DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair> rows =
                    (resp != null && resp.getBody() != null && resp.getBody().getKeyPairs() != null)
                            ? resp.getBody().getKeyPairs().getKeyPair()
                            : null;
            if (rows == null || rows.isEmpty()) {
                return null;
            }
            for (DescribeKeyPairsResponseBody.DescribeKeyPairsResponseBodyKeyPairsKeyPair kp : rows) {
                if (kp != null && keyPairName.equals(kp.getKeyPairName())) {
                    return kp;
                }
            }
            if (rows.size() < LOOKUP_PAGE_SIZE) {
                return null;
            }
        }
        log.warn("阿里云 DescribeKeyPairs 分页达到上限({} 页)，密钥对 {} 的查找结果可能不完整", MAX_LIST_PAGES, keyPairName);
        return null;
    }

    private SshKeyPairRef importKeyPair(com.aliyun.ecs20140526.Client ecs,
                                        String regionId,
                                        String name,
                                        String publicKeyBody,
                                        String fallbackFp) throws Exception {
        ImportKeyPairResponse resp = ecs.importKeyPair(new ImportKeyPairRequest()
                .setRegionId(regionId)
                .setKeyPairName(name)
                .setPublicKeyBody(publicKeyBody));
        String fp = (resp != null && resp.getBody() != null && !isBlank(resp.getBody().getKeyPairFingerPrint()))
                ? resp.getBody().getKeyPairFingerPrint()
                : fallbackFp;
        return new SshKeyPairRef(name, fp, true);
    }

    /**
     * 计算 OpenSSH 公钥二进制主体的 MD5 十六进制指纹（与阿里云 KeyPairFingerPrint 格式对齐）
     */
    static String sshPublicKeyMd5Hex(String publicKeyBody) {
        if (isBlank(publicKeyBody)) {
            return "";
        }
        try {
            String[] parts = publicKeyBody.trim().split("\\s+");
            if (parts.length < 2) {
                return "";
            }
            byte[] keyBytes = Base64.getDecoder().decode(parts[1]);
            byte[] md5 = MessageDigest.getInstance("MD5").digest(keyBytes);
            StringBuilder sb = new StringBuilder(md5.length * 2);
            for (byte b : md5) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception ex) {
            return "";
        }
    }

    private static boolean fingerprintMatches(String cloudFp, String localMd5, String localSha256) {
        if (isBlank(cloudFp)) {
            return false;
        }
        String norm = cloudFp.trim().replace(":", "").toLowerCase(Locale.ROOT);
        return (!isBlank(localMd5) && norm.equals(localMd5.toLowerCase(Locale.ROOT)))
                || (!isBlank(localSha256) && norm.equals(localSha256.toLowerCase(Locale.ROOT)));
    }

    private static String ruleKey(String protocol, String portRange, String cidr) {
        return (protocol == null ? "" : protocol.trim().toLowerCase(Locale.ROOT))
                + "|" + (portRange == null ? "" : portRange.trim())
                + "|" + (cidr == null ? "" : cidr.trim());
    }

    private String toJsonArray(Collection<String> values) throws JsonProcessingException {
        return objectMapper.writeValueAsString(values);
    }

    private static List<List<String>> chunkList(List<String> items, int chunkSize) {
        List<List<String>> chunks = new ArrayList<List<String>>();
        if (items == null || items.isEmpty()) {
            return chunks;
        }
        for (int i = 0; i < items.size(); i += chunkSize) {
            chunks.add(new ArrayList<String>(items.subList(i, Math.min(items.size(), i + chunkSize))));
        }
        return chunks;
    }

    private static String joinNonBlank(Collection<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (!isBlank(v)) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(v.trim());
            }
        }
        return sb.toString();
    }

    private static String trimTrailingDash(String s) {
        String res = s;
        while (res.endsWith("-") && res.length() > 1) {
            res = res.substring(0, res.length() - 1);
        }
        return res;
    }

    /**
     * 按阿里云 Linux HostName 规则（2~64 字符、仅 [a-zA-Z0-9.-]、无首尾 '.'/'-'、无连续 '..'）清洗主机名
     */
    static String sanitizeHostName(String raw, boolean uniqueSuffix) {
        if (isBlank(raw)) {
            return "cpa-vm";
        }
        String cleaned = raw.trim().replace('_', '-').replaceAll("[^a-zA-Z0-9.\\-]", "-");
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", ".");
        }
        cleaned = cleaned.replaceAll("^[.\\-]+", "").replaceAll("[.\\-]+$", "");
        int maxLen = uniqueSuffix ? 58 : 64;
        if (cleaned.length() > maxLen) {
            cleaned = cleaned.substring(0, maxLen).replaceAll("[.\\-]+$", "");
        }
        if (cleaned.length() < 2) {
            return "cpa-vm";
        }
        return cleaned;
    }

    private static boolean isHardAuthFailure(String errCode) {
        if (isBlank(errCode)) {
            return false;
        }
        String trimmed = errCode.trim();
        if (STS_POLICY_FALLBACK_CODES.contains(trimmed)) {
            return false;
        }
        if (trimmed.startsWith("Forbidden")) {
            return true;
        }
        for (String prefix : HARD_AUTH_ERROR_PREFIXES) {
            if (trimmed.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private <T> T invoke(CheckedSupplier<T> call) {
        try {
            return call.get();
        } catch (CpaException ex) {
            throw ex;
        } catch (ProviderException ex) {
            throw ex;
        } catch (TeaException ex) {
            String errCode = isBlank(ex.getCode()) ? "AliyunTeaError" : ex.getCode();
            String reqId = extractRequestId(ex.getData());
            boolean throttling = AliyunModelMapper.isThrottlingErrorCode(errCode);
            String msg = isBlank(ex.getMessage()) ? "阿里云 OpenAPI 调用失败" : ex.getMessage();
            throw new ProviderException(CODE, errCode, msg, reqId, throttling, ex);
        } catch (TeaUnretryableException ex) {
            throw new ProviderException(CODE, "NetworkError", "阿里云 OpenAPI 网络异常: " + ex.getMessage(), null, false, ex);
        } catch (Exception ex) {
            throw new ProviderException(CODE, "SdkError", "阿里云 SDK 调用异常: " + ex.getMessage(), null, false, ex);
        }
    }

    private static String extractRequestId(Map<String, Object> data) {
        if (data == null || data.isEmpty()) {
            return null;
        }
        Object v = data.get("RequestId");
        if (v == null) {
            v = data.get("requestId");
        }
        return v == null ? null : String.valueOf(v);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get() throws Exception;
    }
}
